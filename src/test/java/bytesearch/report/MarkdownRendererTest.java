package bytesearch.report;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownRendererTest {

    private static Finding finding(String artifact, int index, Severity severity) {
        return Finding.builder()
                .severity(severity)
                .code(FindingCode.MISSING_METHOD)
                .consumerArtifact(artifact)
                .consumerClass("c/User" + index)
                .consumerMethod("use()V")
                .lines(List.of(index + 1))
                .targetArtifact("target")
                .targetMember("t/Api.<init> ()V")
                .expectedRuntimeError("java.lang.NoSuchMethodError")
                .message("Constructor t/Api.<init> ()V not found")
                .build();
    }

    private static Report report(List<Finding> findings) {
        final int errors = (int) findings.stream().filter(f -> f.severity() == Severity.ERROR).count();
        final int warnings = (int) findings.stream().filter(f -> f.severity() == Severity.WARNING).count();
        return new Report("bytesearch", "1.0", "check-linkage-errors", "diff", null, null, true, null, List.of(), List.of(),
                Map.of(), new Report.Counts(errors, warnings, 0, 0, 0, 0), findings, List.of());
    }

    @Test
    void verdicts() {
        assertTrue(new MarkdownRenderer().render(report(List.of()))
                .contains(":white_check_mark: no linkage problems found"));
        assertTrue(new MarkdownRenderer().render(report(List.of(finding("a", 0, Severity.WARNING))))
                .contains(":warning: passed with 1 warning"));
        final String failing = new MarkdownRenderer().render(report(List.of(finding("a", 0, Severity.ERROR))));
        assertTrue(failing.startsWith(MarkdownRenderer.MARKER + "\n"));
        assertTrue(failing.contains(":x: 1 error, 0 warnings"));
        assertTrue(failing.contains("`t/Api.<init> ()V`"), failing);
        assertTrue(failing.contains("Constructor t/Api.&lt;init&gt; ()V not found"), failing);
    }

    @Test
    void sectionsWithManyFindingsAreCollapsed() {
        final List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            findings.add(finding("big", i, Severity.ERROR));
        }
        findings.add(finding("small", 0, Severity.WARNING));
        final String markdown = new MarkdownRenderer().render(report(findings));
        assertTrue(markdown.contains("#### big (6 errors)\n\n<details><summary>6 findings</summary>"), markdown);
        assertTrue(markdown.contains("#### small (1 warning)\n\n- "), markdown);
        assertTrue(markdown.indexOf("#### big") < markdown.indexOf("#### small"), "errors first");
    }

    @Test
    void sizeIsCapped() {
        final List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            findings.add(finding("a", i, Severity.ERROR));
        }
        final int limit = 5_000;
        final String markdown = new MarkdownRenderer(limit).render(report(findings));
        assertTrue(markdown.length() <= limit, "length " + markdown.length());
        assertTrue(markdown.matches("(?s).*_\\d+ more findings in the JSON report\\._\n$"), markdown);
        assertTrue(markdown.contains("</details>"), "collapsed section is closed");
        assertFalse(new MarkdownRenderer().render(report(findings)).contains("more findings"));
    }
}
