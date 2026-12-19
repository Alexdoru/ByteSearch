package bytesearch.report;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
    /** GitHub treats {@code @name} as a mention unless the {@code @} follows a word character. */
    private static final Pattern MENTION = Pattern.compile("(?<![\\w`])@[A-Za-z0-9](?:[\\w$/-]|\\.(?=\\w))*");

    private final int limit;
    private final boolean showIgnored;

    public MarkdownRenderer() {
        this(DEFAULT_LIMIT);
    }

    public MarkdownRenderer(int limit) {
        this(limit, false);
    }

    public MarkdownRenderer(int limit, boolean showIgnored) {
        this.limit = limit;
        this.showIgnored = showIgnored;
    }

    @Override
    public String render(Report report) {
        final StringBuilder out = new StringBuilder();
        out.append(MARKER).append('\n');
        header(out, report);
        int remaining = (int) report.findings().stream()
                .filter(f -> f.counts() || f.preexisting() || showIgnored && f.ignored())
                .count();
        boolean truncated = false;
        for (final Map.Entry<String, List<Finding>> section : ReportSections.byArtifact(report.findings()).entrySet()) {
            final List<Finding> findings = section.getValue();
            final int written = section(out, "#### " + escape(section.getKey()) + " (" + sectionCounts(findings) + ")",
                    findings, FindingGroups.group(findings).size() > COLLAPSE_THRESHOLD, null);
            remaining -= written;
            if (written < findings.size()) {
                truncated = true;
                break;
            }
        }
        if (!truncated) {
            final List<Finding> preexisting = ReportSections.preexisting(report.findings());
            final int written = section(out, null, preexisting, true, "Pre-existing problems, not caused by this change ("
                    + FindingGroups.group(preexisting).size() + ")");
            remaining -= written;
            truncated = written < preexisting.size();
        }
        if (!truncated && showIgnored) {
            final List<Finding> ignored = ReportSections.ignored(report.findings());
            final int written = section(out, null, ignored, true,
                    "Ignored by configuration (" + FindingGroups.group(ignored).size() + ")");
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
        final Map<FindingCode, Integer> byCode = ReportSections.countsByCode(report.findings());
        if (!byCode.isEmpty()) {
            out.append("**By code:** ").append(byCode.entrySet().stream()
                    .map(e -> "`" + e.getKey() + "` " + e.getValue()).collect(Collectors.joining(" | ")))
                    .append('\n').append('\n');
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
        final List<FindingGroups.Group> groups = FindingGroups.group(findings);
        if (collapse) {
            out.append("<details><summary>")
                    .append(summary != null ? escape(summary) : ReportSections.plural(groups.size(), "problem"))
                    .append("</summary>\n\n");
        }
        int written = 0;
        for (final FindingGroups.Group group : groups) {
            final String block = (written == 0 ? "" : "\n") + group(group);
            if (out.length() + block.length() + FOOTER_RESERVE > limit) {
                break;
            }
            out.append(block);
            written += group.size();
        }
        if (collapse) {
            out.append("\n</details>\n");
        }
        out.append('\n');
        return written;
    }

    private static String group(FindingGroups.Group group) {
        final Finding first = group.first();
        final StringBuilder out = new StringBuilder("- ");
        out.append("**").append(first.preexisting() ? "PRE-EXISTING" : first.severity().name()).append("** `")
                .append(first.code()).append("` `").append(first.targetMember()).append('`');
        if (first.targetArtifact() != null) {
            out.append(" in ").append(escape(first.targetArtifact()));
        }
        for (final Finding f : group.findings()) {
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
        }
        out.append("  \n  ").append(escape(first.message()));
        if (first.ignored()) {
            out.append("  \n  _Ignored: ")
                    .append(escape(first.ignoreReason() == null ? "no reason given" : first.ignoreReason()))
                    .append('_');
        }
        return out.append('\n').toString();
    }

    private static String sectionCounts(List<Finding> findings) {
        final int errors = FindingGroups.count(findings, f -> f.severity() == Severity.ERROR);
        final int warnings = FindingGroups.count(findings, f -> f.severity() == Severity.WARNING);
        final int infos = FindingGroups.count(findings, f -> f.severity() == Severity.INFO);
        final StringBuilder out = new StringBuilder();
        if (errors > 0) {
            out.append(ReportSections.plural(errors, "error"));
        }
        if (warnings > 0) {
            out.append(out.isEmpty() ? "" : ", ").append(ReportSections.plural(warnings, "warning"));
        }
        if (infos > 0) {
            out.append(out.isEmpty() ? "" : ", ").append(infos).append(" info");
        }
        return out.toString();
    }

    /**
     * Escapes text outside code spans so names like {@code <init>} aren't read as HTML, and puts annotation names
     * like {@code @Inject} in code spans so GitHub doesn't read them as user mentions.
     */
    static String escape(String text) {
        final Matcher mention = MENTION.matcher(text);
        final StringBuilder out = new StringBuilder();
        int start = 0;
        while (mention.find()) {
            out.append(escapePlain(text.substring(start, mention.start()))).append('`').append(mention.group())
                    .append('`');
            start = mention.end();
        }
        return out.append(escapePlain(text.substring(start))).toString();
    }

    private static String escapePlain(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("*", "\\*")
                .replace("_", "\\_");
    }
}
