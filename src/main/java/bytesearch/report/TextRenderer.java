package bytesearch.report;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Terminal output, grouped by consumer artifact. */
public final class TextRenderer implements Renderer {

    private static final String NL = System.lineSeparator();

    private final boolean showIgnored;

    public TextRenderer() {
        this(false);
    }

    public TextRenderer(boolean showIgnored) {
        this.showIgnored = showIgnored;
    }

    @Override
    public String render(Report report) {
        final StringBuilder out = new StringBuilder();
        final Report.Counts counts = report.counts();
        out.append("ByteSearch ").append(report.command()).append(report.mode().equals("all") ? " --all" : "")
                .append(": ").append(counts.errors() > 0 ? "FAILED" : "OK").append(" - ")
                .append(ReportSections.summary(counts));
        if (report.mode().equals("all")) {
            out.append(", ").append(counts.unknown()).append(" unknown");
        } else {
            out.append(", ").append(counts.preexisting()).append(" pre-existing");
        }
        if (counts.ignored() > 0) {
            out.append(", ").append(counts.ignored()).append(" ignored");
        }
        out.append(NL);
        if (report.label() != null || report.classpathVersion() != null) {
            out.append("Classpath: ").append(report.label() == null ? "" : report.label());
            if (report.classpathVersion() != null) {
                out.append(" (").append(report.classpathVersion()).append(")");
            }
            out.append(NL);
        }
        final Map<FindingCode, Integer> byCode = ReportSections.countsByCode(report.findings());
        if (!byCode.isEmpty()) {
            out.append("By code: ").append(byCode.entrySet().stream()
                    .map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", "))).append(NL);
        }
        if (!report.platformProvided()) {
            out.append("Note: no platform classes given (--platform); lookups reaching them are reported as unknown.")
                    .append(NL);
        }
        if (!report.missing().isEmpty()) {
            out.append("Not checked (missing from the classpath): ")
                    .append(report.missing().stream().map(Report.MissingArtifact::name)
                            .collect(Collectors.joining(", ")))
                    .append(NL);
        }
        ReportSections.byArtifact(report.findings()).forEach((heading, findings) -> section(out, heading, findings));
        section(out, "Pre-existing", ReportSections.preexisting(report.findings()));
        if (showIgnored) {
            section(out, "Ignored", ReportSections.ignored(report.findings()));
        }
        return out.toString();
    }

    private static void section(StringBuilder out, String heading, List<Finding> findings) {
        if (findings.isEmpty()) {
            return;
        }
        out.append(NL).append("== ").append(heading).append(" ==").append(NL);
        for (final FindingGroups.Group group : FindingGroups.group(findings)) {
            out.append(NL);
            renderGroup(out, group);
        }
    }

    private static void renderGroup(StringBuilder out, FindingGroups.Group group) {
        final Finding first = group.first();
        out.append("  ").append(first.preexisting() ? "PRE-EXISTING" : first.severity().name()).append(' ')
                .append(first.code()).append("  ").append(first.targetMember());
        if (first.targetArtifact() != null) {
            out.append(" in ").append(first.targetArtifact());
        }
        out.append(NL);
        for (final Finding f : group.findings()) {
            out.append("      ").append(ReportSections.location(f));
            final String lines = ReportSections.lines(f);
            if (!lines.isEmpty()) {
                out.append(' ').append(lines);
            }
            if (f.sourceFile() != null) {
                out.append(" (").append(f.sourceFile()).append(')');
            }
            if (f.expectedRuntimeError() != null) {
                out.append("  [").append(f.expectedRuntimeError()).append(']');
            }
            out.append(NL);
            if (f.sourceUrl() != null) {
                out.append("        ").append(f.sourceUrl()).append(NL);
            }
        }
        out.append("      ").append(first.message()).append(NL);
        if (first.ignored()) {
            out.append("      ignored: ")
                    .append(first.ignoreReason() == null ? "(no reason given)" : first.ignoreReason()).append(NL);
        }
    }
}
