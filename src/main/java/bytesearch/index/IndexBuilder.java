package bytesearch.index;

import bytesearch.ToolInfo;
import bytesearch.config.ConfigLoader;
import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.load.JarInputs;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.Artifact;
import bytesearch.metadata.MetadataFile;
import bytesearch.metadata.MetadataLoader;
import com.google.gson.Gson;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Runs {@code index}: parses a classpath and platform classes once and writes them to an index file (SPEC §A6). */
public final class IndexBuilder {

    private final PrintStream log;
    private final IndexFormat format;

    /** @param log receives warnings */
    public IndexBuilder(PrintStream log) {
        this(log, IndexFormat.current());
    }

    IndexBuilder(PrintStream log, IndexFormat format) {
        this.log = log;
        this.format = format;
    }

    /**
     * @param configs  only their reflectionApis matter: the facts extracted for them are stored in the index
     * @param previous an earlier index file whose sections are reused for unchanged jars; may be null
     * @param infoOut  where to write the info JSON; may be null
     */
    public record Options(List<String> classpath, List<String> platform, Path metadata, List<Path> configs,
                          Path previous, Path out, Path infoOut) {

        public Options {
            classpath = List.copyOf(classpath);
            platform = List.copyOf(platform);
            configs = List.copyOf(configs);
        }
    }

    /** @param reused top-level artifacts taken from the previous index instead of being parsed */
    public record Result(IndexInfo info, IndexSummary summary, int reused, Map<String, Long> timingsMs) {
    }

    public Result run(Options options) {
        if (options.classpath().isEmpty()) {
            throw new UsageException("--classpath is required");
        }
        final long start = System.nanoTime();
        final Map<String, Long> timings = new LinkedHashMap<>();
        final Diagnostics diagnostics = new Diagnostics();
        final MetadataFile metadata = options.metadata() == null
                ? MetadataFile.EMPTY
                : MetadataLoader.read(options.metadata());
        final String reflectionApis = new Gson().toJson(ConfigLoader.load(options.configs()).reflectionApis());
        final PreviousIndex previous = options.previous() == null
                ? null
                : PreviousIndex.open(format, options.previous(), reflectionApis, diagnostics);

        long phase = System.nanoTime();
        final ArtifactLoader loader = new ArtifactLoader(diagnostics, previous);
        final List<Artifact> classpath = loader.loadAll(JarInputs.expand(options.classpath()));
        final List<Artifact> platform = loader.loadAll(JarInputs.expand(options.platform()));
        final List<Artifact> classpathAll = new ArrayList<>();
        classpath.forEach(top -> classpathAll.addAll(top.withDescendants()));
        MetadataLoader.apply(metadata, classpathAll, diagnostics);
        timings.put("load", millisSince(phase));

        phase = System.nanoTime();
        final IndexHeader header = new IndexHeader(format.formatVersion(), ToolInfo.version(),
                Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(), metadata.label(), metadata.version(),
                metadata.missing(), reflectionApis);
        format.write(new IndexData(header, classpath, platform), options.out());
        timings.put("write", millisSince(phase));

        final IndexSummary summary = format.summary(options.out());
        final IndexInfo info = IndexInfo.of(options.out(), summary);
        if (options.infoOut() != null) {
            write(options.infoOut(), info.toJson());
        }
        timings.put("total", millisSince(start));
        for (final String warning : diagnostics.warnings()) {
            log.println("warning: " + warning);
        }
        return new Result(info, summary, previous == null ? 0 : previous.reusedCount(), timings);
    }

    private static void write(Path file, String content) {
        try {
            final Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file + ": " + e.getMessage(), e);
        }
    }

    private static long millisSince(long nanos) {
        return (System.nanoTime() - nanos) / 1_000_000;
    }
}
