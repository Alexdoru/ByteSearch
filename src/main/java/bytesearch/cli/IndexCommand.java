package bytesearch.cli;

import bytesearch.index.IndexBuilder;
import bytesearch.index.IndexEntry;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;

@Command(name = "index", mixinStandardHelpOptions = true,
        description = "Indexes a classpath and platform classes into one index file for check-linkage-errors --index.")
final class IndexCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = {"--classpath", "-cp"}, arity = "1..*", required = true, paramLabel = "<jar|dir>",
            description = "The jars to index. A directory is scanned non-recursively, dir/** recursively.")
    private List<String> classpath = new ArrayList<>();

    @Option(names = "--platform", arity = "1..*", paramLabel = "<jar|dir>",
            description = "Classes the runtime provides that aren't part of the classpath.")
    private List<String> platform = new ArrayList<>();

    @Option(names = "--metadata", paramLabel = "<file>", description = "Metadata file for the --classpath jars.")
    private Path metadata;

    @Option(names = "--config", arity = "1..*", paramLabel = "<file>",
            description = "Config files whose reflectionApis are extracted into the index.")
    private List<Path> configs = new ArrayList<>();

    @Option(names = "--previous", paramLabel = "<index file>",
            description = "An earlier index file; jars with the same sha256 are taken from it instead of parsed.")
    private Path previous;

    @Option(names = "--out", required = true, paramLabel = "<file>", description = "The index file to write.")
    private Path out;

    @Option(names = "--info-out", paramLabel = "<file>", description = "Also write the index file's info JSON.")
    private Path infoOut;

    @Option(names = "--verbose", description = "Print timings.")
    private boolean verbose;

    @Override
    public Integer call() {
        final PrintStream log = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        final IndexBuilder.Result result = new IndexBuilder(log).run(
                new IndexBuilder.Options(classpath, platform, metadata, configs, previous, out, infoOut));
        final PrintWriter stdout = spec.commandLine().getOut();
        final long topLevel = result.summary().entries().stream().filter(IndexEntry::topLevel).count();
        final int classes = result.summary().entries().stream().mapToInt(IndexEntry::classCount).sum();
        stdout.printf(Locale.ROOT, "Indexed %d artifacts (%d classes) into %s: %s%s, %.1f s%n",
                result.summary().entries().size(), classes, out, ByteSizes.format(result.summary().fileSize()),
                previous == null ? "" : ", " + result.reused() + " of " + topLevel + " jars reused from "
                        + previous.getFileName(),
                result.timingsMs().get("total") / 1000.0);
        if (verbose) {
            result.timingsMs().forEach((name, ms) -> stdout.println("[timing] " + name + ": " + ms + " ms"));
        }
        stdout.flush();
        return Main.EXIT_OK;
    }
}
