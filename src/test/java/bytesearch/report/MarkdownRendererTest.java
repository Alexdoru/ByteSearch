package bytesearch.report;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownRendererTest {

    /** A finding in consumer class c/User{index} about a target member of its own, t/Api.m{index}. */
    private static Finding finding(String artifact, int index, Severity severity) {
        return finding(artifact, index, severity, "t/Api.m" + index + " ()V", "Method t/Api.m" + index + " ()V not found");
    }

    private static Finding finding(String artifact, int index, Severity severity, String target, String message) {
        return Finding.builder()
                .severity(severity)
                .code(FindingCode.MISSING_METHOD)
                .consumerArtifact(artifact)
                .consumerClass("c/User" + index)
                .consumerMethod("use()V")
                .lines(List.of(index + 1))
                .targetArtifact("target")
                .targetMember(target)
                .expectedRuntimeError("java.lang.NoSuchMethodError")
                .message(message)
                .build();
    }

    private static Report report(List<Finding> findings) {
        final int errors = FindingGroups.count(findings, f -> f.severity() == Severity.ERROR);
        final int warnings = FindingGroups.count(findings, f -> f.severity() == Severity.WARNING);
        return new Report("bytesearch", "1.0", "check-linkage", "diff", null, null, true, null, List.of(), List.of(),
                Map.of(), new Report.Counts(errors, warnings, 0, 0, 0, 0), findings, List.of());
    }

    @Test
    void verdicts() {
        assertTrue(new MarkdownRenderer().render(report(List.of()))
                .contains(":white_check_mark: no linkage problems found"));
        assertTrue(new MarkdownRenderer().render(report(List.of(finding("a", 0, Severity.WARNING))))
                .contains(":warning: passed with 1 warning"));
        final String failing = new MarkdownRenderer().render(report(List.of(finding("a", 0, Severity.ERROR,
                "t/Api.<init> ()V", "Constructor t/Api.<init> ()V not found"))));
        assertTrue(failing.startsWith(MarkdownRenderer.MARKER + "\n"));
        assertTrue(failing.contains(":x: 1 error, 0 warnings"));
        assertTrue(failing.contains("`t/Api.<init> ()V`"), failing);
        assertTrue(failing.contains("Constructor t/Api.&lt;init&gt; ()V not found"), failing);
    }

    @Test
    void annotationNamesAreNotMentions() {
        final String markdown = new MarkdownRenderer().render(report(List.of(finding("a", 0, Severity.ERROR,
                "t/Api.m ()V", "@Inject handler h_1()V: @At(\"INVOKE\", target = t/Api.m()V) matches nothing in @Pseudo."))));
        assertTrue(markdown.contains("`@Inject` handler h\\_1()V: `@At`(\"INVOKE\", target = t/Api.m()V) matches nothing"
                + " in `@Pseudo`."), markdown);
        assertFalse(markdown.matches("(?s).*(?<![\\w`])@\\w.*"), markdown);
    }

    @Test
    void sectionsWithManyFindingsAreCollapsed() {
        final List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            findings.add(finding("big", i, Severity.ERROR));
        }
        findings.add(finding("small", 0, Severity.WARNING));
        final String markdown = new MarkdownRenderer().render(report(findings));
        assertTrue(markdown.contains("#### big (6 errors)\n\n<details><summary>6 problems</summary>"), markdown);
        assertTrue(markdown.contains("not found\n\n- **ERROR**"), "blank line between entries");
        assertTrue(markdown.contains("#### small (1 warning)\n\n- "), markdown);
        assertTrue(markdown.indexOf("#### big") < markdown.indexOf("#### small"), "errors first");
    }

    @Test
    void countsPerCodeAtTheTop() {
        final Finding field = finding("a", 3, Severity.ERROR).toBuilder().code(FindingCode.MISSING_FIELD).build();
        final Finding repeated = finding("a", 4, Severity.ERROR, "t/Api.m0 ()V", "Method t/Api.m0 ()V not found");
        final String markdown = new MarkdownRenderer().render(report(List.of(
                finding("a", 0, Severity.ERROR), finding("a", 1, Severity.ERROR), repeated, field)));
        assertTrue(markdown.contains("**By code:** `MISSING_METHOD` 2 | `MISSING_FIELD` 1\n\n"), markdown);
        assertTrue(markdown.indexOf("**By code:**") < markdown.indexOf("#### a"), "at the top");
        assertFalse(new MarkdownRenderer().render(report(List.of())).contains("By code"));
    }

    @Test
    void sameProblemFromSeveralMethodsIsOneEntry() {
        final String target = "t/Api.gone ()V";
        final String message = "Method t/Api.gone ()V not found";
        final Finding first = finding("a", 1, Severity.ERROR, target, message);
        final Finding second = finding("a", 2, Severity.ERROR, target, message).toBuilder().lines(List.of(7, 9)).build();
        final String markdown = new MarkdownRenderer().render(report(List.of(first, second)));
        assertTrue(markdown.contains(":x: 1 error, 0 warnings"), markdown);
        assertTrue(markdown.contains("#### a (1 error)\n\n"
                + "- **ERROR** `MISSING_METHOD` `t/Api.gone ()V` in target  \n"
                + "  `c/User1.use()V` line 2 - `java.lang.NoSuchMethodError`  \n"
                + "  `c/User2.use()V` lines 7, 9 - `java.lang.NoSuchMethodError`  \n"
                + "  Method t/Api.gone ()V not found\n"), markdown);
    }

    @Test
    void ignoredFindingsAreListedOnlyWhenAsked() {
        final Finding ignored = finding("a", 1, Severity.ERROR).toBuilder().ignored(true, "why").build();
        final Report report = report(List.of(finding("a", 0, Severity.ERROR), ignored));
        final String hidden = new MarkdownRenderer().render(report);
        assertFalse(hidden.contains("Ignored by configuration"), hidden);
        assertFalse(hidden.contains("more finding"), hidden);
        final String shown = new MarkdownRenderer(MarkdownRenderer.DEFAULT_LIMIT, true).render(report);
        assertTrue(shown.contains("<details><summary>Ignored by configuration (1)</summary>"), shown);
        assertTrue(shown.contains("_Ignored: why_"), shown);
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
