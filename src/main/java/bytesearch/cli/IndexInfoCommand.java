package bytesearch.cli;

import bytesearch.index.IndexFormat;
import bytesearch.index.IndexInfo;
import bytesearch.index.IndexSummary;
import bytesearch.index.IndexSummaryPrinter;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;

@Command(name = "index-info", mixinStandardHelpOptions = true,
        description = "Prints an index file's header and artifacts, with versions and sizes.")
final class IndexInfoCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Parameters(paramLabel = "<index file>")
    private Path file;

    @Option(names = "--json", description = "Print the info JSON (as written by index --info-out) instead.")
    private boolean json;

    @Override
    public Integer call() {
        final IndexSummary summary = IndexFormat.current().summary(file);
        final PrintWriter out = spec.commandLine().getOut();
        if (json) {
            out.print(IndexInfo.of(file, summary).toJson());
        } else {
            IndexSummaryPrinter.print(out, file, summary);
        }
        out.flush();
        return Main.EXIT_OK;
    }
}
