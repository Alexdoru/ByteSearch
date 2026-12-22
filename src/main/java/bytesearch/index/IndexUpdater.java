package bytesearch.index;

import bytesearch.ToolInfo;
import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.load.JarInputs;
import bytesearch.core.load.ReflectionApi;
import bytesearch.core.load.ReflectionApis;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.Artifact;
import bytesearch.metadata.MetadataFile;
import bytesearch.metadata.MetadataLoader;
import com.google.gson.Gson;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runs {@code update-index}: writes a new index file made of an index file's artifacts, with jars replacing some of
 * its classpath artifacts (SPEC §A6.4). The result is the same as a full build with those jars.
 */
public final class IndexUpdater {

    private final PrintWriter progress;
    private final PrintWriter log;
    private final IndexFormat format = IndexFormat.current();

    /**
     * @param progress receives the replaced artifacts, the written index file's summary and the timings per phase
     * @param log      receives warnings
     */
    public IndexUpdater(PrintWriter progress, PrintWriter log) {
        this.progress = progress;
        this.log = log;
    }

    /** @param infoOut where to write the info JSON; may be null */
    public record Options(Path index, List<String> jars, Path metadata, Path out, Path infoOut) {

        public Options {
            jars = List.copyOf(jars);
        }
    }

    public IndexBuilder.Result run(Options options) {
        if (options.jars().isEmpty()) {
            throw new UsageException("update-index needs at least one jar with --new");
        }
        final long start = System.nanoTime();
        final Map<String, Long> timings = new LinkedHashMap<>();
        final Diagnostics diagnostics = new Diagnostics();
        final IndexSummary summary = format.summary(options.index());
        final IndexHeader indexHeader = summary.header();
        if (!indexHeader.toolVersion().equals(ToolInfo.version())) {
            throw new UsageException("Index file " + options.index() + " was written by bytesearch "
                    + indexHeader.toolVersion() + ", this is bytesearch " + ToolInfo.version()
                    + ": update-index only updates files written by the same version. Build a new one with index.");
        }
        final MetadataFile metadata = options.metadata() == null
                ? MetadataFile.EMPTY
                : MetadataLoader.read(options.metadata());

        long phase = System.nanoTime();
        final ArtifactLoader loader = new ArtifactLoader(diagnostics,
                ReflectionApis.withCustom(reflectionApis(indexHeader)));
        final List<Artifact> jars = loader.loadAll(JarInputs.expand(options.jars()));
        final List<Artifact> jarsAll = new ArrayList<>();
        jars.forEach(top -> jarsAll.addAll(top.withDescendants()));
        final List<MetadataFile.Entry> unmatched = MetadataLoader.apply(metadata, jarsAll);
        final Set<String> replacedNames = checkReplacements(options.index(), summary.entries(), jars);
        final Set<String> keptNames = keptNames(summary.entries(), replacedNames);
        MetadataLoader.warnUnmatched(unmatched.stream().filter(entry -> !keptNames.contains(entry.name())).toList(),
                diagnostics);
        timings.put("load", IndexBuilder.millisSince(phase));

        phase = System.nanoTime();
        final IndexData data = format.read(options.index(),
                entry -> entry.role() == IndexEntry.Role.PLATFORM || !replacedNames.contains(entry.name()));
        timings.put("read", IndexBuilder.millisSince(phase));

        phase = System.nanoTime();
        final IndexHeader header = new IndexHeader(format.formatVersion(), ToolInfo.version(),
                Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                metadata.label() != null ? metadata.label() : indexHeader.label(),
                metadata.version() != null ? metadata.version() : indexHeader.version(),
                metadata.missing() != null ? metadata.missing() : indexHeader.missing(),
                indexHeader.reflectionApis());
        final List<Artifact> classpath = ArtifactReplacement.merge(summary.entries(), IndexEntry.Role.CLASSPATH,
                data.classpath(), jars);
        format.write(new IndexData(header, classpath, data.platform()), options.out());
        timings.put("write", IndexBuilder.millisSince(phase));

        printReplacements(summary.entries(), jars);
        return IndexBuilder.finish(options.out(), options.infoOut(), start, timings, diagnostics, progress, log);
    }

    /** Every jar must replace a classpath artifact, so a wrong name can't add a second copy to the classpath. */
    private static Set<String> checkReplacements(Path index, List<IndexEntry> entries, List<Artifact> jars) {
        final Set<String> classpathNames = new HashSet<>();
        final Set<String> platformNames = new HashSet<>();
        for (final IndexEntry entry : entries) {
            if (entry.topLevel()) {
                (entry.role() == IndexEntry.Role.PLATFORM ? platformNames : classpathNames).add(entry.name());
            }
        }
        final Map<String, Artifact> byName = new HashMap<>();
        for (final Artifact jar : jars) {
            final Artifact other = byName.putIfAbsent(jar.getName(), jar);
            if (other != null) {
                throw new UsageException(other.getPath() + " and " + jar.getPath() + " are both named \""
                        + jar.getName() + "\": each jar replaces the index artifacts with its name, so give only one");
            }
            if (classpathNames.contains(jar.getName())) {
                continue;
            }
            if (platformNames.contains(jar.getName())) {
                throw new UsageException(jar.getPath() + " is named \"" + jar.getName() + "\", which is a platform "
                        + "artifact of " + index + ": platform artifacts can't be replaced, build a new index with "
                        + "index --platform");
            }
            throw new UsageException(jar.getPath() + " is named \"" + jar.getName() + "\", which matches no classpath "
                    + "artifact of " + index + ": update-index only replaces artifacts. Give the jar's name with "
                    + "--metadata, or build a new index with index to add one.");
        }
        return byName.keySet();
    }

    /** The names of the index artifacts that are copied: those not under a replaced top-level artifact. */
    private static Set<String> keptNames(List<IndexEntry> entries, Set<String> replacedNames) {
        final boolean[] replaced = new boolean[entries.size()];
        final Set<String> kept = new HashSet<>();
        for (int i = 0; i < entries.size(); i++) {
            final IndexEntry entry = entries.get(i);
            replaced[i] = entry.topLevel()
                    ? entry.role() == IndexEntry.Role.CLASSPATH && replacedNames.contains(entry.name())
                    : entry.parent() < i && replaced[entry.parent()];
            if (!replaced[i]) {
                kept.add(entry.name());
            }
        }
        return kept;
    }

    private static List<ReflectionApi> reflectionApis(IndexHeader header) {
        if (header.reflectionApis() == null) {
            return List.of();
        }
        return List.of(new Gson().fromJson(header.reflectionApis(), ReflectionApi[].class));
    }

    private void printReplacements(List<IndexEntry> entries, List<Artifact> jars) {
        for (final Artifact jar : jars) {
            final List<String> replaced = entries.stream()
                    .filter(entry -> entry.topLevel() && entry.role() == IndexEntry.Role.CLASSPATH
                            && entry.name().equals(jar.getName()))
                    .map(entry -> describe(entry.version(), entry.origin()))
                    .toList();
            progress.println("Replaced " + jar.getName() + String.join(", ", replaced) + " with"
                    + describe(jar.getVersion(), jar.getOrigin()));
        }
        progress.println();
    }

    private static String describe(String version, String origin) {
        return (version == null ? "" : " " + version) + " [" + origin + "]";
    }
}
