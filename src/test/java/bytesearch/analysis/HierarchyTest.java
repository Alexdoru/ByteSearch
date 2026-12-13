package bytesearch.analysis;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static bytesearch.support.Findings.assertClean;
import static bytesearch.support.Findings.assertError;
import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A4.3. */
class HierarchyTest {

    @TempDir
    Path dir;

    @Test
    void superclassBecameFinal() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Base { }")
                .newer("package t; public final class Base { }")
                .consumer("package c; public class Sub extends t.Base { }")
                .findings(), FindingCode.FINAL_CLASS_EXTENDED);
        assertError(finding, "java.lang.VerifyError");
        assertEquals("t/Base", finding.targetMember());
        assertEquals("c/Sub", finding.consumerClass());
    }

    @Test
    void overriddenMethodBecameFinal() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Base { public void hook() { } }")
                .newer("package t; public class Base { public final void hook() { } }")
                .consumer("package c; public class Sub extends t.Base { @Override public void hook() { } }")
                .findings(), FindingCode.FINAL_METHOD_OVERRIDDEN);
        assertError(finding, "java.lang.VerifyError");
        assertEquals("hook()V", finding.consumerMethod());
        assertEquals("t/Base.hook ()V", finding.targetMember());
    }

    @Test
    void packagePrivateFinalMethodInAnotherPackageIsNotOverridden() {
        assertClean(new Scenario(dir)
                .old("package t; public class Base { void hook() { } }")
                .newer("package t; public class Base { final void hook() { } }")
                .consumer("package c; public class Sub extends t.Base { void hook() { } }")
                .run());
    }

    @Test
    void abstractMethodAddedToSuperclass() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public abstract class Base { }")
                .newer("package t; public abstract class Base { public abstract void added(); }")
                .consumer("package c; public class Impl extends t.Base { }")
                .findings(), FindingCode.ABSTRACT_NOT_IMPLEMENTED);
        assertError(finding, "java.lang.AbstractMethodError");
        assertEquals("t/Base.added ()V", finding.targetMember());
    }

    @Test
    void abstractMethodAddedToInterface() {
        single(new Scenario(dir)
                .old("package t; public interface Service { void run(); }")
                .newer("package t; public interface Service { void run(); void added(); }")
                .consumer("package c; public class Impl implements t.Service { public void run() { } }")
                .findings(), FindingCode.ABSTRACT_NOT_IMPLEMENTED, "t/Service.added ()V");
    }

    @Test
    void abstractMethodAddedToInheritedInterfaceOfAConsumerSuperclass() {
        single(new Scenario(dir)
                .old("package t; public interface Service { }")
                .newer("package t; public interface Service { void added(); }")
                .consumer("package c; public abstract class Middle implements t.Service { }",
                        "package c; public class Impl extends Middle { }")
                .findings(), FindingCode.ABSTRACT_NOT_IMPLEMENTED);
    }

    @Test
    void defaultMethodAddedIsNotReported() {
        assertClean(new Scenario(dir)
                .old("package t; public interface Service { void run(); }")
                .newer("package t; public interface Service { void run(); default void added() { } }")
                .consumer("package c; public class Impl implements t.Service { public void run() { } }")
                .run());
    }

    @Test
    void abstractConsumerOrAlreadyImplementedIsNotReported() {
        assertClean(new Scenario(dir)
                .old("package t; public interface Service { }")
                .newer("package t; public interface Service { void added(); }")
                .consumer("package c; public abstract class Partial implements t.Service { }",
                        "package c; public class Full implements t.Service { public void added() { } }")
                .run());
    }

    @Test
    void overrideNoLongerOverrides() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Base { public void hook(int x) { } }")
                .newer("package t; public class Base { public void hook(long x) { } }")
                .consumer("package c; public class Sub extends t.Base { @Override public void hook(int x) { } }")
                .findings(), FindingCode.OVERRIDE_LOST);
        assertEquals(Severity.WARNING, finding.severity());
        assertEquals("hook(I)V", finding.consumerMethod());
        assertEquals("descriptor changed from (I)V to (J)V", finding.hint());
    }

    @Test
    void changedInterfaceMethodIsOneErrorNotAlsoAnOverrideWarning() {
        final List<Finding> findings = new Scenario(dir)
                .old("package t; public interface Service { void run(int x); }")
                .newer("package t; public interface Service { void run(long x); }")
                .consumer("package c; public class Impl implements t.Service { public void run(int x) { } }")
                .findings();
        single(findings, FindingCode.ABSTRACT_NOT_IMPLEMENTED, "t/Service.run (J)V");
        assertTrue(findings.stream().noneMatch(f -> f.code() == FindingCode.OVERRIDE_LOST), findings.toString());
    }

    @Test
    void unchangedHierarchyHasNoFindings() {
        final String base = """
                package t;
                public abstract class Base implements Comparable<Base> {
                    public abstract void run();
                    protected void hook() { }
                    public final void fixed() { }
                }
                """;
        assertClean(new Scenario(dir)
                .both(base)
                .consumer("""
                        package c;
                        public class Impl extends t.Base {
                            public void run() { }
                            @Override protected void hook() { }
                            public int compareTo(t.Base other) { return 0; }
                        }
                        """)
                .run());
    }
}
