package bytesearch.cli;

import bytesearch.index.IndexEntry;
import bytesearch.index.IndexFormat;
import bytesearch.index.IndexHeader;
import bytesearch.index.IndexInfo;
import bytesearch.index.IndexSummary;
import bytesearch.metadata.MetadataFile;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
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
            print(out, summary);
        }
        out.flush();
        return Main.EXIT_OK;
    }

    private void print(PrintWriter out, IndexSummary summary) {
        final IndexHeader header = summary.header();
        final List<IndexEntry> entries = summary.entries();
        out.printf("%s: index format version %d, written by bytesearch %s at %s%n", file.getFileName(),
                header.formatVersion(), header.toolVersion(), header.created());
        if (header.label() != null || header.version() != null) {
            out.println("Classpath: " + (header.label() == null ? "" : header.label())
                    + (header.version() == null ? "" : " " + header.version()));
        }
        final long platform = entries.stream().filter(e -> e.role() == IndexEntry.Role.PLATFORM).count();
        out.printf(Locale.ROOT, "%s, %d artifacts (%d classpath, %d platform), %d classes%n",
                ByteSizes.format(summary.fileSize()), entries.size(), entries.size() - platform, platform,
                entries.stream().mapToInt(IndexEntry::classCount).sum());
        for (final MetadataFile.Missing missing : header.missing()) {
            out.println("Missing: " + missing.name() + (missing.version() == null ? "" : " " + missing.version())
                    + (missing.reason() == null ? "" : " (" + missing.reason() + ")"));
        }
        out.println();
        out.printf(Locale.ROOT, "%-9s %8s %10s  %s%n", "ROLE", "CLASSES", "SIZE", "ARTIFACT");
        for (final IndexEntry entry : entries) {
            out.printf(Locale.ROOT, "%-9s %8d %10s  %s%s  [%s]%n", entry.role().name().toLowerCase(Locale.ROOT),
                    entry.classCount(), ByteSizes.format(entry.sectionSize()), entry.name(),
                    entry.version() == null ? "" : " " + entry.version(), entry.origin());
        }
    }
}
