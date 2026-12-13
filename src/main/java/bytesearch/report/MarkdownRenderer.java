package bytesearch.report;

import java.util.List;
import java.util.Map;

/**
 * Markdown for PR comments and CI job summaries (SPEC §A4.9): a verdict line, then a section per consumer
 * artifact, capped in size.
 */
public final class MarkdownRenderer implements Renderer {

    public static final String MARKER = "<!-- bytesearch-report -->";
    public static final int DEFAULT_LIMIT = 60_000;

    /** A section with more findings than this is collapsed. */
    private static final int COLLAPSE_THRESHOLD = 5;
    /** Room kept for closing tags and the truncation note. */
    private static final int FOOTER_RESERVE = 200;

    private final int limit;

    public MarkdownRenderer() {
        this(DEFAULT_LIMIT);
    }

    public MarkdownRenderer(int limit) {
        this.limit = limit;
    }

    @Override
    public String render(Report report) {
        final StringBuilder out = new StringBuilder();
        out.append(MARKER).append('\n');
        header(out, report);
        int remaining = (int) report.findings().stream().filter(f -> f.counts() || f.preexisting() || f.ignored())
                .count();
        boolean truncated = false;
        for (final Map.Entry<String, List<Finding>> section : ReportSections.byArtifact(report.findings()).entrySet()) {
            final List<Finding> findings = section.getValue();
            final int written = section(out, "#### " + escape(section.getKey()) + " (" + sectionCounts(findings) + ")",
                    findings, findings.size() > COLLAPSE_THRESHOLD, null);
            remaining -= written;
            if (written < findings.size()) {
                truncated = true;
                break;
            }
        }
        if (!truncated) {
            final List<Finding> preexisting = ReportSections.preexisting(report.findings());
            final int written = section(out, null, preexisting, true,
                    "Pre-existing problems, not caused by this change (" + preexisting.size() + ")");
            remaining -= written;
            truncated = written < preexisting.size();
        }
        if (!truncated) {
            final List<Finding> ignored = ReportSections.ignored(report.findings());
            final int written = section(out, null, ignored, true, "Ignored by configuration (" + ignored.size() + ")");
            remaining -= written;
        }
        if (remaining > 0) {
            out.append('\n').append("_").append(ReportSections.plural(remaining, "more finding"))
                    .append(" in the JSON report._\n");
        }
        return out.toString();
    }

    private static void header(StringBuilder out, Report report) {
        final Report.Counts counts = report.counts();
        out.append("### ByteSearch: ");
        if (counts.errors() > 0) {
            out.append(":x: ").append(ReportSections.summary(counts));
        } else if (counts.warnings() > 0) {
            out.append(":warning: passed with ").append(ReportSections.plural(counts.warnings(), "warning"));
        } else {
            out.append(":white_check_mark: no linkage problems found");
        }
        out.append('\n').append('\n');
        final StringBuilder details = new StringBuilder();
        if (report.label() != null || report.classpathVersion() != null) {
            details.append("**Classpath:** ").append(escape(report.label() == null ? "" : report.label()));
            if (report.classpathVersion() != null) {
                details.append(" (").append(escape(report.classpathVersion())).append(')');
            }
        }
        if (report.mode().equals("all")) {
            append(details, counts.unknown() + " unknown (not decidable without more classes)");
        } else if (counts.preexisting() > 0) {
            append(details, ReportSections.plural(counts.preexisting(), "pre-existing problem")
                    + " (not caused by this change)");
        }
        if (counts.ignored() > 0) {
            append(details, counts.ignored() + " ignored by configuration");
        }
        if (!details.isEmpty()) {
            out.append(details).append('\n').append('\n');
        }
        if (!report.platformProvided()) {
            out.append("> No platform classes were given, so references into them can only be reported as warnings.\n");
        }
        if (!report.missing().isEmpty()) {
            out.append("> Not checked (missing from the classpath): ");
            for (int i = 0; i < report.missing().size(); i++) {
                final Report.MissingArtifact missing = report.missing().get(i);
                out.append(i == 0 ? "" : ", ").append(escape(missing.name()));
                if (missing.reason() != null) {
                    out.append(" (").append(escape(missing.reason())).append(')');
                }
            }
            out.append('\n');
        }
        if (!report.platformProvided() || !report.missing().isEmpty()) {
            out.append('\n');
        }
    }

    private static void append(StringBuilder details, String text) {
        details.append(details.isEmpty() ? "" : " | ").append(text);
    }

    /** @return how many findings fit under the size limit */
    private int section(StringBuilder out, String heading, List<Finding> findings, boolean collapse, String summary) {
        if (findings.isEmpty()) {
            return 0;
        }
        if (heading != null) {
            out.append(heading).append('\n').append('\n');
        }
        if (collapse) {
            out.append("<details><summary>")
                    .append(summary != null ? escape(summary) : ReportSections.plural(findings.size(), "finding"))
                    .append("</summary>\n\n");
        }
        int written = 0;
        for (final Finding finding : findings) {
            final String block = finding(finding);
            if (out.length() + block.length() + FOOTER_RESERVE > limit) {
                break;
            }
            out.append(block);
            written++;
        }
        if (collapse) {
            out.append("\n</details>\n");
        }
        out.append('\n');
        return written;
    }

    private static String finding(Finding f) {
        final StringBuilder out = new StringBuilder("- ");
        out.append("**").append(f.preexisting() ? "PRE-EXISTING" : f.severity().name()).append("** `")
                .append(f.code()).append("` `").append(f.targetMember()).append('`');
        if (f.targetArtifact() != null) {
            out.append(" in ").append(escape(f.targetArtifact()));
        }
        out.append("  \n  ");
        final String location = "`" + ReportSections.location(f) + "`";
        if (f.sourceUrl() != null) {
            out.append('[').append(location).append("](").append(f.sourceUrl()).append(')');
        } else {
            out.append(location);
        }
        final String lines = ReportSections.lines(f);
        if (!lines.isEmpty()) {
            out.append(' ').append(lines);
        }
        if (f.expectedRuntimeError() != null) {
            out.append(" - `").append(f.expectedRuntimeError()).append('`');
        }
        out.append("  \n  ").append(escape(f.message()));
        if (f.hint() != null) {
            out.append("  \n  _Hint: ").append(escape(f.hint())).append('_');
        }
        if (f.ignored()) {
            out.append("  \n  _Ignored: ").append(escape(f.ignoreReason() == null ? "no reason given" : f.ignoreReason()))
                    .append('_');
        }
        return out.append('\n').toString();
    }

    private static String sectionCounts(List<Finding> findings) {
        final long errors = findings.stream().filter(f -> f.severity() == Severity.ERROR).count();
        final long warnings = findings.stream().filter(f -> f.severity() == Severity.WARNING).count();
        final long infos = findings.size() - errors - warnings;
        final StringBuilder out = new StringBuilder();
        if (errors > 0) {
            out.append(ReportSections.plural((int) errors, "error"));
        }
        if (warnings > 0) {
            out.append(out.isEmpty() ? "" : ", ").append(ReportSections.plural((int) warnings, "warning"));
        }
        if (infos > 0) {
            out.append(out.isEmpty() ? "" : ", ").append(infos).append(" info");
        }
        return out.toString();
    }

    /** Escapes text outside code spans so names like {@code <init>} aren't read as HTML. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("*", "\\*")
                .replace("_", "\\_");
    }
}
