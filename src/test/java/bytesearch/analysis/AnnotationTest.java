package bytesearch.analysis;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Report;
import bytesearch.report.Severity;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static bytesearch.support.Findings.assertClean;
import static bytesearch.support.Findings.assertError;
import static bytesearch.support.Findings.assertNone;
import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A4.11. */
class AnnotationTest {

    private static final String MODE = "package t; public enum Mode { SLOW, FAST }";
    private static final String NEW_MODE = "package t; public enum Mode { SLOW }";
    private static final String GONE = "package t; public class Gone { }";

    @TempDir
    Path dir;

    private static String tag(String retention, String body) {
        return "package t; import java.lang.annotation.*; @Retention(RetentionPolicy." + retention
                + ") public @interface Tag { " + body + " }";
    }

    private Scenario scenario(String oldTag, String newTag, String... consumer) {
        return new Scenario(dir)
                .old(oldTag, MODE, GONE)
                .newer(newTag, NEW_MODE)
                .consumer(consumer)
                .options(b -> b.annotations(true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RUNTIME", "CLASS"})
    void elementRemovedWhileStillSetIsAWarning(String retention) {
        final List<Finding> findings = scenario(tag(retention, "int priority() default 0;"), tag(retention, ""), """
                package c;
                @t.Tag(priority = 1)
                public class User { }
                """).findings();
        final Finding finding = single(findings, FindingCode.ANNOTATION_ELEMENT_MISSING, "t/Tag.priority");
        assertEquals(Severity.WARNING, finding.severity());
        assertNull(finding.expectedRuntimeError());
        assertNull(finding.consumerMethod());
        assertEquals("target-new", finding.targetArtifact());
        assertEquals("@t/Tag on class c/User: element priority() is missing from t/Tag", finding.message());
        assertEquals(1, findings.size(), findings.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RUNTIME", "CLASS"})
    void elementThatLosesItsDefaultIsRequired(String retention) {
        final List<Finding> findings = scenario(tag(retention, "int priority() default 0;"),
                tag(retention, "int priority();"), """
                        package c;
                        public class User {
                            @t.Tag Runnable handler;
                        }
                        """).findings();
        final Finding finding = single(findings, FindingCode.ANNOTATION_ELEMENT_REQUIRED, "t/Tag.priority");
        assertError(finding, "java.lang.annotation.IncompleteAnnotationException");
        assertEquals("@t/Tag on field c/User.handler: element priority() isn't set and has no default",
                finding.message());
        assertEquals(1, findings.size(), findings.toString());
    }

    @Test
    void changedElementTypesAreMismatches() {
        final List<Finding> findings = scenario(tag("RUNTIME", "int priority(); String name(); int[] ids();"),
                tag("RUNTIME", "String priority(); String[] name(); long[] ids();"), """
                        package c;
                        @t.Tag(priority = 1, name = "x", ids = {})
                        public class User { }
                        """).findings();
        final Finding priority = single(findings, FindingCode.ANNOTATION_ELEMENT_TYPE_MISMATCH, "t/Tag.priority");
        assertError(priority, "java.lang.annotation.AnnotationTypeMismatchException");
        assertEquals("@t/Tag on class c/User: the value of element priority() doesn't match its type java.lang.String",
                priority.message());
        single(findings, FindingCode.ANNOTATION_ELEMENT_TYPE_MISMATCH, "t/Tag.name");
        assertEquals(2, findings.size(), findings.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RUNTIME", "CLASS"})
    void removedEnumConstantsAndClassesNamedByValues(String retention) {
        final String body = "Mode mode(); Class<?>[] types();";
        final List<Finding> findings = scenario(tag(retention, body), tag(retention, body), """
                package c;
                public class User {
                    @t.Tag(mode = t.Mode.FAST, types = {String.class, t.Gone[].class})
                    void run() { }
                }
                """).findings();
        final Finding constant = single(findings, FindingCode.ANNOTATION_ENUM_CONSTANT_MISSING, "t/Mode.FAST");
        assertError(constant, "java.lang.EnumConstantNotPresentException");
        assertEquals("run()V", constant.consumerMethod());
        assertEquals("@t/Tag on method c/User.run()V: enum constant t/Mode.FAST is missing", constant.message());
        final Finding type = single(findings, FindingCode.ANNOTATION_CLASS_VALUE_MISSING, "t/Gone");
        assertError(type, "java.lang.TypeNotPresentException");
        assertEquals("target", type.targetArtifact());
        assertEquals(2, findings.size(), findings.toString());
    }

    @Test
    void valuesNamingTargetClassesAreCheckedInAnyAnnotation() {
        final List<Finding> findings = scenario(tag("RUNTIME", ""), tag("RUNTIME", ""), """
                package c;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                public @interface Local {
                    t.Mode mode() default t.Mode.FAST;
                    Class<?> type() default Object.class;
                }
                """, """
                package c;
                @Local(mode = t.Mode.SLOW, type = t.Gone.class)
                public class User { }
                """).findings();
        final Finding type = single(findings, FindingCode.ANNOTATION_CLASS_VALUE_MISSING, "t/Gone");
        assertEquals("@c/Local on class c/User: class t/Gone is missing", type.message());
        final Finding constant = single(findings, FindingCode.ANNOTATION_ENUM_CONSTANT_MISSING, "t/Mode.FAST");
        assertEquals("c/Local", constant.consumerClass());
        assertEquals("mode()Lt/Mode;", constant.consumerMethod());
        assertEquals("the default value of c/Local.mode(): enum constant t/Mode.FAST is missing", constant.message());
        assertEquals(2, findings.size(), findings.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RUNTIME", "CLASS"})
    void removedAnnotationTypeIsAWarning(String retention) {
        final List<Finding> findings = new Scenario(dir)
                .old(tag(retention, ""), "package t; public class Api { }")
                .newer("package t; public class Api { }")
                .consumer("package c; @t.Tag public class User { }")
                .options(b -> b.annotations(true))
                .findings();
        final Finding finding = single(findings, FindingCode.ANNOTATION_TYPE_MISSING, "t/Tag");
        assertEquals(Severity.WARNING, finding.severity());
        assertNull(finding.expectedRuntimeError());
        assertEquals("target", finding.targetArtifact());
        assertEquals(1, findings.size(), findings.toString());
    }

    @Test
    void annotationTypeThatBecameAnInterface() {
        final List<Finding> findings = scenario(tag("RUNTIME", "int priority() default 0;"),
                "package t; public interface Tag { int priority(); }",
                "package c; @t.Tag public class User { }").findings();
        assertEquals(Severity.WARNING,
                single(findings, FindingCode.ANNOTATION_TYPE_CHANGED, "t/Tag").severity());
        assertEquals(1, findings.size(), findings.toString());
    }

    @Test
    void runtimeRetentionDroppedHidesTheAnnotationFromReflection() {
        final List<Finding> findings = scenario(tag("RUNTIME", ""), tag("CLASS", ""),
                "package c; @t.Tag public class User { }").findings();
        final Finding finding = single(findings, FindingCode.ANNOTATION_RETENTION_CHANGED, "t/Tag");
        assertEquals(Severity.WARNING, finding.severity());
        assertEquals("@t/Tag on class c/User: t/Tag has CLASS retention, so reflection doesn't see this annotation",
                finding.message());
        assertEquals(1, findings.size(), findings.toString());
    }

    @Test
    void classRetentionChangesAreInvisibleToReflection() {
        assertClean(scenario(tag("CLASS", ""), tag("SOURCE", ""),
                "package c; @t.Tag public class User { }").run());
    }

    @Test
    void parameterAndNestedAnnotations() {
        final String tags = """
                package t;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.RUNTIME)
                public @interface Tags { Tag[] value(); }
                """;
        final List<Finding> findings = new Scenario(dir)
                .old(tag("RUNTIME", "int priority() default 0;"), tags)
                .newer(tag("RUNTIME", ""), tags)
                .consumer("""
                        package c;
                        @t.Tags({@t.Tag, @t.Tag(priority = 2)})
                        public class User {
                            void handle(String name, @t.Tag(priority = 1) int count) { }
                        }
                        """)
                .options(b -> b.annotations(true))
                .findings();
        assertEquals(2, findings.size(), findings.toString());
        final Finding nested = findings.stream().filter(f -> f.consumerMethod() == null).findFirst().orElseThrow();
        assertEquals("@t/Tag in @t/Tags.value[1] on class c/User: element priority() is missing from t/Tag",
                nested.message());
        final Finding parameter = findings.stream().filter(f -> f.consumerMethod() != null).findFirst().orElseThrow();
        assertEquals("handle(Ljava/lang/String;I)V", parameter.consumerMethod());
        assertEquals("@t/Tag on parameter 1 of c/User.handle(Ljava/lang/String;I)V: element priority() is missing "
                + "from t/Tag", parameter.message());
    }

    @Test
    void unchangedAnnotationsAreClean() {
        final String body = "int priority() default 0; String name(); Mode mode() default Mode.SLOW; "
                + "Class<?>[] types() default {}; Deprecated nested() default @Deprecated;";
        final String source = """
                package c;
                @t.Tag(name = "x", mode = t.Mode.SLOW, types = {t.Mode.class, int.class},
                       nested = @Deprecated(since = "1"))
                public class User {
                    @t.Tag(name = "y") int field;
                    void run(@t.Tag(name = "z", priority = 3) int x) { }
                }
                """;
        assertClean(new Scenario(dir)
                .both(tag("RUNTIME", body), MODE)
                .consumer(source)
                .options(b -> b.annotations(true))
                .run());
    }

    @Test
    void problemsThatAlreadyExistedArePreexisting() {
        final Scenario scenario = new Scenario(dir)
                .stub(tag("RUNTIME", "int priority() default 0;"))
                .both(tag("RUNTIME", ""), "package t; public class Api { }")
                .consumer("package c; @t.Tag(priority = 1) public class User { }")
                .options(b -> b.annotations(true));
        final Report report = scenario.run();
        assertNone(report.findings());
        assertEquals(1, report.counts().preexisting());

        final Finding listed = single(scenario.run(scenario.baseOptions().showPreexisting(true).build()).findings(),
                FindingCode.ANNOTATION_ELEMENT_MISSING);
        assertTrue(listed.preexisting());
        assertEquals(Severity.INFO, listed.severity());
    }

    @Test
    void nothingIsReportedWithoutTheOption() {
        final String body = "int priority() default 0; Mode mode() default Mode.SLOW;";
        assertClean(scenario(tag("RUNTIME", body), tag("CLASS", "Mode mode();"),
                "package c; @t.Tag(priority = 1, mode = t.Mode.FAST) public class User { }")
                .options(b -> b.annotations(false))
                .run());
    }

    @Test
    void wholeClasspathReportsElementAndValueProblemsOnly() throws Exception {
        final Scenario scenario = new Scenario(dir)
                .stub("""
                        package lib;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.CLASS)
                        public @interface Nullable { }
                        """, "package lib; public class Elsewhere { }")
                .old(tag("RUNTIME", "int priority() default 0; Mode mode() default Mode.SLOW; Class<?> type() "
                        + "default Object.class;"), MODE)
                .newer(tag("CLASS", "Mode mode() default Mode.SLOW; Class<?> type() default Object.class;"),
                        NEW_MODE)
                .consumer("""
                        package c;
                        @t.Tag(priority = 1, mode = t.Mode.FAST, type = lib.Elsewhere.class)
                        @Deprecated
                        public class User {
                            @lib.Nullable Object value;
                        }
                        """);
        final Path classpath = dir.resolve("all");
        Files.createDirectories(classpath);
        Files.copy(scenario.classpathDir().resolve("consumer.jar"), classpath.resolve("consumer.jar"));
        Files.copy(scenario.newJar(), classpath.resolve("target.jar"));
        final LinkageOptions.Builder options = LinkageOptions.builder()
                .all(true)
                .classpath(List.of(classpath.toString()))
                .annotations(true);

        final Report report = scenario.run(options.build());
        assertEquals(2, report.findings().size(), report.findings().toString());
        assertEquals(Severity.WARNING,
                single(report.findings(), FindingCode.ANNOTATION_ELEMENT_MISSING, "t/Tag.priority").severity());
        assertError(single(report.findings(), FindingCode.ANNOTATION_ENUM_CONSTANT_MISSING, "t/Mode.FAST"),
                "java.lang.EnumConstantNotPresentException");
        assertEquals(1, report.counts().unknown());

        final Finding unknown = single(scenario.run(options.showUnknown(true).build()).findings(),
                FindingCode.PLATFORM_UNKNOWN);
        assertEquals("lib/Elsewhere", unknown.targetMember());
        assertEquals(Severity.INFO, unknown.severity());
    }
}
