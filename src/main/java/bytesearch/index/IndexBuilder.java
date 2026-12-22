package bytesearch.index;

import bytesearch.ToolInfo;
import bytesearch.config.ConfigLoader;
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

import java.io.IOException;
import java.io.PrintWriter;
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

    private final PrintWriter progress;
    private final PrintWriter log;
    private final IndexFormat format = IndexFormat.current();

    /**
     * @param progress receives the written index file's summary and the timings per phase
     * @param log      receives warnings
     */
    public IndexBuilder(PrintWriter progress, PrintWriter log) {
        this.progress = progress;
        this.log = log;
    }

    /**
     * @param configs only their reflectionApis matter: the facts extracted for them are stored in the index
     * @param infoOut where to write the info JSON; may be null
     */
    public record Options(List<String> classpath, List<String> platform, Path metadata, List<Path> configs,
                          Path out, Path infoOut) {

        public Options {
            classpath = List.copyOf(classpath);
            platform = List.copyOf(platform);
            configs = List.copyOf(configs);
        }
    }

    public record Result(IndexInfo info, IndexSummary summary, Map<String, Long> timingsMs) {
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
        final List<ReflectionApi> customApis = ConfigLoader.load(options.configs()).reflectionApis();
        final String reflectionApis = new Gson().toJson(customApis);

        long phase = System.nanoTime();
        final ArtifactLoader loader = new ArtifactLoader(diagnostics, ReflectionApis.withCustom(customApis));
        final List<Artifact> classpath = loader.loadAll(JarInputs.expand(options.classpath()));
        final List<Artifact> platform = loader.loadAll(JarInputs.expand(options.platform()));
        final List<Artifact> classpathAll = new ArrayList<>();
        classpath.forEach(top -> classpathAll.addAll(top.withDescendants()));
        MetadataLoader.apply(metadata, classpathAll, diagnostics);
        timings.put("load", millisSince(phase));

        phase = System.nanoTime();
        final IndexHeader header = new IndexHeader(format.formatVersion(), ToolInfo.version(),
                Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(), metadata.label(), metadata.version(),
                metadata.missingOrEmpty(), reflectionApis);
        format.write(new IndexData(header, classpath, platform), options.out());
        timings.put("write", millisSince(phase));
        return finish(options.out(), options.infoOut(), start, timings, diagnostics, progress, log);
    }

    /** Writes the info JSON and prints the written file's summary, the timings and the warnings. */
    static Result finish(Path out, Path infoOut, long start, Map<String, Long> timings, Diagnostics diagnostics,
                         PrintWriter progress, PrintWriter log) {
        final IndexSummary summary = IndexFormat.current().summary(out);
        final IndexInfo info = IndexInfo.of(out, summary);
        if (infoOut != null) {
            write(infoOut, info.toJson());
        }
        timings.put("total", millisSince(start));
        IndexSummaryPrinter.print(progress, out, summary);
        timings.forEach((name, ms) -> progress.println("[timing] " + name + ": " + ms + " ms"));
        progress.flush();
        for (final String warning : diagnostics.warnings()) {
            log.println("warning: " + warning);
        }
        log.flush();
        return new Result(info, summary, timings);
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

    static long millisSince(long nanos) {
        return (System.nanoTime() - nanos) / 1_000_000;
    }
}
