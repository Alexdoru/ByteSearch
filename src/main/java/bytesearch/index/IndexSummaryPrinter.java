package bytesearch.index;

import bytesearch.metadata.MetadataFile;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** The human-readable description of an index file printed by {@code index-info}, {@code index} and check-linkage. */
public final class IndexSummaryPrinter {

    private IndexSummaryPrinter() {
    }

    public static void print(PrintWriter out, Path file, IndexSummary summary) {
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
        out.flush();
    }
}
