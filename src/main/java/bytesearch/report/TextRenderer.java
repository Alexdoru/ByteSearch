package bytesearch.report;

import java.util.List;
import java.util.stream.Collectors;

/** Terminal output, grouped by consumer artifact. */
public final class TextRenderer implements Renderer {

    private static final String NL = System.lineSeparator();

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
        section(out, "Ignored", ReportSections.ignored(report.findings()));
        return out.toString();
    }

    private static void section(StringBuilder out, String heading, List<Finding> findings) {
        if (findings.isEmpty()) {
            return;
        }
        out.append(NL).append("== ").append(heading).append(" ==").append(NL);
        findings.forEach(finding -> renderFinding(out, finding));
    }

    private static void renderFinding(StringBuilder out, Finding f) {
        out.append("  ").append(f.preexisting() ? "PRE-EXISTING" : f.severity().name()).append(' ')
                .append(f.code()).append("  ").append(ReportSections.location(f));
        final String lines = ReportSections.lines(f);
        if (!lines.isEmpty()) {
            out.append(' ').append(lines);
        }
        if (f.sourceFile() != null) {
            out.append(" (").append(f.sourceFile()).append(')');
        }
        out.append(NL);
        out.append("      -> ").append(f.targetMember());
        if (f.targetArtifact() != null) {
            out.append(" in ").append(f.targetArtifact());
        }
        if (f.expectedRuntimeError() != null) {
            out.append("  [").append(f.expectedRuntimeError()).append(']');
        }
        out.append(NL);
        out.append("      ").append(f.message()).append(NL);
        if (f.hint() != null) {
            out.append("      hint: ").append(f.hint()).append(NL);
        }
        if (f.ignored()) {
            out.append("      ignored: ").append(f.ignoreReason() == null ? "(no reason given)" : f.ignoreReason())
                    .append(NL);
        }
        if (f.sourceUrl() != null) {
            out.append("      ").append(f.sourceUrl()).append(NL);
        }
    }
}
