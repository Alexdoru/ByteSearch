package bytesearch.report;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextRendererTest {

    private static Finding finding(int index) {
        return Finding.builder()
                .severity(Severity.ERROR)
                .code(FindingCode.MISSING_METHOD)
                .consumerArtifact("a")
                .consumerClass("c/User" + index)
                .consumerMethod("use()V")
                .targetMember("t/Api.m" + index + " ()V")
                .message("Method t/Api.m" + index + " ()V not found")
                .build();
    }

    @Test
    void ignoredFindingsAreListedOnlyWhenAsked() {
        final Finding ignored = finding(1).toBuilder().ignored(true, "why").build();
        final Report report = new Report("bytesearch", "1.0", "check-linkage", "diff", null, null, true, null,
                List.of(), List.of(), Map.of(), new Report.Counts(1, 0, 0, 0, 0, 1), List.of(finding(0), ignored),
                List.of());
        final String hidden = new TextRenderer().render(report);
        assertTrue(hidden.contains(", 1 ignored"), hidden);
        assertFalse(hidden.contains("== Ignored =="), hidden);
        assertFalse(hidden.contains("t/Api.m1"), hidden);
        final String shown = new TextRenderer(true).render(report);
        assertTrue(shown.contains("== Ignored =="), shown);
        assertTrue(shown.contains("ignored: why"), shown);
    }

    @Test
    void artifactsAreSortedRegardlessOfCase() {
        final List<Finding> findings = List.of(
                finding(0).toBuilder().consumerArtifact("beta").build(),
                finding(1).toBuilder().consumerArtifact("gamma").build(),
                finding(2).toBuilder().consumerArtifact("Alpha").build());
        final Report report = new Report("bytesearch", "1.0", "check-linkage", "diff", null, null, true, null,
                List.of(), List.of(), Map.of(), new Report.Counts(3, 0, 0, 0, 0, 0),
                findings.stream().sorted(FindingDeduplicator.ORDER).toList(), List.of());
        final String text = new TextRenderer().render(report);
        assertTrue(text.indexOf("== Alpha ==") < text.indexOf("== beta ==")
                && text.indexOf("== beta ==") < text.indexOf("== gamma =="), text);
    }
}
