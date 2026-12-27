package bytesearch.analysis;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Report;
import bytesearch.report.Severity;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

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

    private Scenario defaultAddedToService(String... consumer) {
        return new Scenario(dir)
                .old("package t; public interface Service { }")
                .newer("package t; public interface Service { default void foo() { } }")
                .consumer(consumer);
    }

    @Test
    void defaultMethodAddedConflictsWithAnotherInterface() {
        final List<Finding> findings = defaultAddedToService(
                "package c; public interface Other { default void foo() { } }",
                "package c; public class Impl implements Other, t.Service { }").findings();
        final Finding finding = single(findings, FindingCode.DEFAULT_METHOD_CONFLICT);
        assertError(finding, "java.lang.IncompatibleClassChangeError");
        assertEquals("c/Impl", finding.consumerClass());
        assertEquals("t/Service.foo ()V", finding.targetMember());
        assertEquals("c/Impl inherits conflicting default methods: c/Other.foo ()V, t/Service.foo ()V",
                finding.message());
        assertEquals(1, findings.size(), findings.toString());
    }

    @Test
    void defaultMethodConflictThroughAbstractSuperclassIsReportedOnTheConcreteClass() {
        final Finding finding = single(defaultAddedToService(
                "package c; public interface Other { default void foo() { } }",
                "package c; public abstract class Middle implements Other, t.Service { }",
                "package c; public class Impl extends Middle { }").findings(), FindingCode.DEFAULT_METHOD_CONFLICT);
        assertEquals("c/Impl", finding.consumerClass());
    }

    @Test
    void defaultMethodConflictUnderASharedAbstractMethodIsNotAlsoUnimplemented() {
        final List<Finding> findings = new Scenario(dir)
                .old("package t; public interface Root { void foo(); }",
                        "package t; public interface Service extends Root { }")
                .newer("package t; public interface Root { void foo(); }",
                        "package t; public interface Service extends Root { default void foo() { } }")
                .consumer("package c; public interface Other extends t.Root { default void foo() { } }",
                        "package c; public class Impl implements t.Root, Other, t.Service { }")
                .findings();
        single(findings, FindingCode.DEFAULT_METHOD_CONFLICT, "t/Service.foo ()V");
        assertEquals(1, findings.size(), findings.toString());
    }

    @Test
    void settledDefaultMethodsAreNotAConflict() {
        assertClean(defaultAddedToService(
                "package c; public interface Other { default void foo() { } }",
                "package c; public class Overrides implements Other, t.Service { public void foo() { } }",
                "package c; public class Base { public void foo() { } }",
                "package c; public class Inherits extends Base implements Other, t.Service { }",
                "package c; public interface Both extends Other, t.Service { default void foo() { } }",
                "package c; public class ThroughSubinterface implements Other, t.Service, Both { }",
                "package c; public abstract class OnlyAbstract implements Other, t.Service { }",
                "package c; public interface Left extends t.Service { }",
                "package c; public interface Right extends t.Service { }",
                "package c; public class Diamond implements Left, Right { }")
                .run());
    }

    @Test
    void defaultMethodNextToAnAbstractOneIsNotAConflict() {
        assertClean(new Scenario(dir)
                .old("package t; public interface Service { }")
                .newer("package t; public interface Service { void foo(); }")
                .consumer("package c; public interface Other { default void foo() { } }",
                        "package c; public class Impl implements t.Service, Other { }")
                .run());
    }

    @Test
    void defaultMethodConflictIsNotReportedWhenASuperclassIsUnknown() {
        assertTrue(defaultAddedToService(
                "package c; public interface Other { default void foo() { } }",
                "package c; public class Impl extends p.Unknown implements Other, t.Service { }")
                .stub("package p; public class Unknown { }")
                .findings().stream().noneMatch(f -> f.code() == FindingCode.DEFAULT_METHOD_CONFLICT));
    }

    @Test
    void existingDefaultMethodConflictIsPreexisting() {
        final ClassWriter impl = new ClassWriter(0);
        impl.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "c/Impl", null, "java/lang/Object",
                new String[]{"c/Other", "t/Service"});
        impl.visitEnd();
        final Report report = new Scenario(dir)
                .both("package t; public interface Service { default void foo() { } }")
                .consumer("package c; public interface Other { default void foo() { } }")
                .consumerClass("c/Impl", impl.toByteArray())
                .run();
        assertEquals(0, report.findings().size(), report.findings().toString());
        assertEquals(1, report.counts().preexisting());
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
