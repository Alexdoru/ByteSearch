package bytesearch.report;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Terminal output, grouped by consumer artifact. */
public final class TextRenderer implements Renderer {

    private static final String NL = System.lineSeparator();

    @Override
    public String render(Report report) {
        final StringBuilder out = new StringBuilder();
        final Report.Counts counts = report.counts();
        final boolean failing = counts.errors() > 0;
        out.append("ByteSearch ").append(report.command()).append(": ")
                .append(failing ? "FAILED" : "OK").append(" - ")
                .append(plural(counts.errors(), "error")).append(", ")
                .append(plural(counts.warnings(), "warning")).append(", ")
                .append(counts.preexisting()).append(" pre-existing").append(NL);
        if (report.label() != null || report.classpathVersion() != null) {
            out.append("Classpath: ").append(nullToEmpty(report.label()));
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
        final Map<String, List<Finding>> byArtifact = new LinkedHashMap<>();
        for (final Finding finding : report.findings()) {
            byArtifact.computeIfAbsent(artifactHeading(finding), k -> new java.util.ArrayList<>()).add(finding);
        }
        byArtifact.forEach((heading, findings) -> {
            out.append(NL).append("== ").append(heading).append(" ==").append(NL);
            for (final Finding finding : findings) {
                renderFinding(out, finding);
            }
        });
        return out.toString();
    }

    private static void renderFinding(StringBuilder out, Finding f) {
        out.append("  ").append(f.preexisting() ? "PRE-EXISTING" : f.severity().name()).append(' ')
                .append(f.code()).append("  ").append(f.consumerClass());
        if (f.consumerMethod() != null) {
            out.append('.').append(f.consumerMethod());
        }
        if (!f.lines().isEmpty()) {
            out.append(" line ").append(f.lines().stream().map(String::valueOf).collect(Collectors.joining(", ")));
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
        if (f.sourceUrl() != null) {
            out.append("      ").append(f.sourceUrl()).append(NL);
        }
    }

    private static String artifactHeading(Finding f) {
        return f.consumerVersion() == null ? f.consumerArtifact() : f.consumerArtifact() + " " + f.consumerVersion();
    }

    private static String plural(int count, String word) {
        return count + " " + word + (count == 1 ? "" : "s");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
