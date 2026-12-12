package bytesearch.support;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public final class Findings {

    private Findings() {
    }

    /** Asserts exactly one finding has the code and returns it. */
    public static Finding single(List<Finding> findings, FindingCode code) {
        final List<Finding> matching = findings.stream().filter(f -> f.code() == code).toList();
        if (matching.size() != 1) {
            fail("Expected exactly one " + code + " finding, got:\n" + describe(findings));
        }
        return matching.get(0);
    }

    public static Finding single(List<Finding> findings, FindingCode code, String targetMember) {
        final List<Finding> matching = findings.stream()
                .filter(f -> f.code() == code && f.targetMember().equals(targetMember))
                .toList();
        if (matching.size() != 1) {
            fail("Expected exactly one " + code + " finding on " + targetMember + ", got:\n" + describe(findings));
        }
        return matching.get(0);
    }

    /** Asserts no findings at all, including pre-existing ones, so false positives in both worlds show up too. */
    public static void assertClean(bytesearch.report.Report report) {
        assertNone(report.findings());
        assertEquals(0, report.counts().preexisting(), "pre-existing problems found");
    }

    public static void assertNone(List<Finding> findings) {
        if (!findings.isEmpty()) {
            fail("Expected no findings, got:\n" + describe(findings));
        }
    }

    public static void assertOnlyCodes(List<Finding> findings, FindingCode... codes) {
        final List<FindingCode> allowed = List.of(codes);
        for (final Finding finding : findings) {
            if (!allowed.contains(finding.code())) {
                fail("Unexpected finding " + finding.code() + ", got:\n" + describe(findings));
            }
        }
        assertTrue(!findings.isEmpty(), "Expected findings with codes " + allowed);
    }

    public static void assertError(Finding finding, String runtimeError) {
        assertEquals(Severity.ERROR, finding.severity(), finding.toString());
        assertEquals(runtimeError, finding.expectedRuntimeError(), finding.toString());
    }

    public static String describe(List<Finding> findings) {
        if (findings.isEmpty()) {
            return "  (none)";
        }
        return findings.stream()
                .map(f -> "  " + f.severity() + " " + f.code() + " " + f.consumerClass() + "." + f.consumerMethod()
                        + " -> " + f.targetMember() + " [" + f.expectedRuntimeError() + "] " + f.message()
                        + (f.hint() == null ? "" : " hint: " + f.hint()))
                .collect(Collectors.joining("\n"));
    }
}
