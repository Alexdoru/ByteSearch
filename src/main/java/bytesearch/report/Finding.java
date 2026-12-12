package bytesearch.report;

import java.util.List;

/**
 * One problem found by an analysis (SPEC §A4.9).
 *
 * @param preexisting  the problem already existed before the change (listed only with --show-preexisting)
 * @param via          how the reference was reached: DIRECT, INVOKEDYNAMIC, CONSTANT_DYNAMIC or LDC
 * @param lines        every line the same problem occurs on, ascending; empty when unknown
 */
public record Finding(Severity severity, FindingCode code, boolean preexisting, String consumerArtifact,
                      String consumerVersion, String consumerClass, String consumerMethod, List<Integer> lines,
                      String sourceFile, String sourceUrl, String targetArtifact, String targetMember,
                      String expectedRuntimeError, String message, String hint, String via) {

    public Finding {
        lines = List.copyOf(lines);
    }

    public Finding withLines(List<Integer> newLines) {
        return new Finding(severity, code, preexisting, consumerArtifact, consumerVersion, consumerClass,
                consumerMethod, newLines, sourceFile, sourceUrl, targetArtifact, targetMember, expectedRuntimeError,
                message, hint, via);
    }

    public Finding withSourceUrl(String url) {
        return new Finding(severity, code, preexisting, consumerArtifact, consumerVersion, consumerClass,
                consumerMethod, lines, sourceFile, url, targetArtifact, targetMember, expectedRuntimeError, message,
                hint, via);
    }
}
