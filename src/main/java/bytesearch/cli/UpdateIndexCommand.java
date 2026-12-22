package bytesearch.cli;

import bytesearch.core.load.UsageException;
import bytesearch.index.ByteSizes;
import bytesearch.index.IndexBuilder;
import bytesearch.index.IndexEntry;
import bytesearch.index.IndexUpdater;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

import java.io.PrintWriter;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;

@Command(name = "update-index", mixinStandardHelpOptions = true,
        description = "Writes a new index file from an index file and jars that replace some of its classpath artifacts.")
final class UpdateIndexCommand implements Callable<Integer> {

    private static final String FULL_BUILD_OPTION = "--classpath";

    @Spec
    private CommandSpec spec;

    @Option(names = "--index", paramLabel = "<file>", description = "The index file to update.")
    private Path index;

    @Option(names = "--new", arity = "1..*", paramLabel = "<jar|dir>",
            description = "Jars that replace the classpath artifacts with the same name. A directory is scanned "
                    + "non-recursively, dir/** recursively.")
    private List<String> jars = new ArrayList<>();

    @Option(names = "--metadata", paramLabel = "<file>",
            description = "Metadata file for the jars; entries of artifacts kept from the index are allowed.")
    private Path metadata;

    @Option(names = "--out", paramLabel = "<file>",
            description = "The index file to write. Default: replace the --index file.")
    private Path out;

    @Option(names = "--info-out", paramLabel = "<file>", description = "Also write the index file's info JSON.")
    private Path infoOut;

    @Option(names = "--no-log", description = "Don't print the progress (timings, index file summary).")
    private boolean noLog;

    /** Only accepted so that giving one fails with a message that explains what to do instead. */
    @Option(names = {FULL_BUILD_OPTION, "-cp", "--platform", "--config"}, arity = "0..*", hidden = true)
    private List<String> fullBuildOptions = new ArrayList<>();

    @Override
    public Integer call() {
        if (spec.commandLine().getParseResult().hasMatchedOption(FULL_BUILD_OPTION)) {
            throw new UsageException("update-index takes no --classpath, --platform or --config: give the jars "
                    + "that replace index artifacts with --new. Changing the platform classes or the reflection APIs "
                    + "needs a full build with index.");
        }
        if (index == null || jars.isEmpty()) {
            throw new UsageException("update-index needs --index <file> and --new <jar|dir>...");
        }
        final Path target = out == null ? index : out;
        final PrintWriter stdout = spec.commandLine().getOut();
        final PrintWriter progress = noLog ? new PrintWriter(Writer.nullWriter()) : stdout;
        final PrintWriter log = noLog ? spec.commandLine().getErr() : stdout;
        final IndexBuilder.Result result = new IndexUpdater(progress, log).run(
                new IndexUpdater.Options(index, jars, metadata, target, infoOut));
        final int classes = result.summary().entries().stream().mapToInt(IndexEntry::classCount).sum();
        stdout.printf(Locale.ROOT, "Updated %s into %s: %d artifacts (%d classes), %s, %.1f s%n", index, target,
                result.summary().entries().size(), classes, ByteSizes.format(result.summary().fileSize()),
                result.timingsMs().get("total") / 1000.0);
        stdout.flush();
        return Main.EXIT_OK;
    }
}
