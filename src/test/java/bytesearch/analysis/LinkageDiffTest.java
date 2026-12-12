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
import static bytesearch.support.Findings.assertNone;
import static bytesearch.support.Findings.assertOnlyCodes;
import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LinkageDiffTest {

    private static final String USER_CALLS_VALUE = """
            package c;
            public class User {
                int use() {
                    return t.Api.value();
                }
            }
            """;

    @TempDir
    Path dir;

    @Test
    void methodRemoved() {
        final List<Finding> findings = new Scenario(dir)
                .old("package t; public class Api { public static int value() { return 1; } }")
                .newer("package t; public class Api { }")
                .consumer(USER_CALLS_VALUE)
                .findings();
        final Finding finding = single(findings, FindingCode.MISSING_METHOD);
        assertError(finding, "java.lang.NoSuchMethodError");
        assertEquals("t/Api.value ()I", finding.targetMember());
        assertEquals("c/User", finding.consumerClass());
        assertEquals("use()I", finding.consumerMethod());
        assertEquals(List.of(4), finding.lines());
        assertEquals("User.java", finding.sourceFile());
        assertEquals("consumer", finding.consumerArtifact());
        assertEquals("target", finding.targetArtifact());
        assertEquals("DIRECT", finding.via());
    }

    @Test
    void methodRenamed() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static int value() { return 1; } }")
                .newer("package t; public class Api { public static int valueOf() { return 1; } }")
                .consumer(USER_CALLS_VALUE)
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("renamed to valueOf?", finding.hint());
    }

    @Test
    void methodDescriptorChanged() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static int value() { return 1; } }")
                .newer("package t; public class Api { public static int value(int x) { return x; } }")
                .consumer(USER_CALLS_VALUE)
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("descriptor changed from ()I to (I)I", finding.hint());
    }

    @Test
    void fieldRemoved() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static int count; }")
                .newer("package t; public class Api { }")
                .consumer("package c; public class User { int use() { return t.Api.count; } }")
                .findings(), FindingCode.MISSING_FIELD);
        assertError(finding, "java.lang.NoSuchFieldError");
        assertEquals("t/Api.count I", finding.targetMember());
    }

    @Test
    void fieldTypeChanged() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static int count; }")
                .newer("package t; public class Api { public static long count; }")
                .consumer("package c; public class User { void use() { t.Api.count = 1; } }")
                .findings(), FindingCode.MISSING_FIELD);
        assertEquals("type changed from I to J", finding.hint());
    }

    @Test
    void classRemoved() {
        final List<Finding> findings = new Scenario(dir)
                .old("package t; public class Gone { public void run() { } }", "package t; public class Stays { }")
                .newer("package t; public class Stays { }")
                .consumer("package c; public class User { void use() { new t.Gone().run(); } }")
                .findings();
        assertOnlyCodes(findings, FindingCode.MISSING_CLASS);
        assertError(single(findings, FindingCode.MISSING_CLASS, "t/Gone"), "java.lang.NoClassDefFoundError");
        single(findings, FindingCode.MISSING_CLASS, "t/Gone.run ()V");
    }

    @Test
    void classMovedPackage() {
        final List<Finding> findings = new Scenario(dir)
                .old("package t.a; public class Helper { public static void help() { } }")
                .newer("package t.b; public class Helper { public static void help() { } }")
                .consumer("package c; public class User { void use() { t.a.Helper.help(); } }")
                .options(b -> b.targets(List.of("target")))
                .findings();
        final Finding finding = single(findings, FindingCode.MISSING_CLASS, "t/a/Helper.help ()V");
        assertTrue(finding.message().contains("t/a/Helper"), finding.message());
    }

    @Test
    void staticMethodBecameInstance() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static void m() { } }")
                .newer("package t; public class Api { public void m() { } }")
                .consumer("package c; public class User { void use() { t.Api.m(); } }")
                .findings(), FindingCode.STATIC_MISMATCH);
        assertError(finding, "java.lang.IncompatibleClassChangeError");
    }

    @Test
    void instanceMethodBecameStatic() {
        single(new Scenario(dir)
                .old("package t; public class Api { public void m() { } }")
                .newer("package t; public class Api { public static void m() { } }")
                .consumer("package c; public class User { void use(t.Api api) { api.m(); } }")
                .findings(), FindingCode.STATIC_MISMATCH);
    }

    @Test
    void instanceFieldBecameStatic() {
        single(new Scenario(dir)
                .old("package t; public class Api { public int size; }")
                .newer("package t; public class Api { public static int size; }")
                .consumer("package c; public class User { int use(t.Api api) { return api.size; } }")
                .findings(), FindingCode.STATIC_MISMATCH);
    }

    @Test
    void classBecameInterface() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Svc { public void go() { } }")
                .newer("package t; public interface Svc { void go(); }")
                .consumer("package c; public class User { void use(t.Svc svc) { svc.go(); } }")
                .findings(), FindingCode.ITF_MISMATCH);
        assertError(finding, "java.lang.IncompatibleClassChangeError");
    }

    @Test
    void interfaceBecameClass() {
        single(new Scenario(dir)
                .old("package t; public interface Svc { void go(); }")
                .newer("package t; public abstract class Svc { public abstract void go(); }")
                .consumer("package c; public class User { void use(t.Svc svc) { svc.go(); } }")
                .findings(), FindingCode.ITF_MISMATCH);
    }

    @Test
    void methodBecamePrivate() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static void m() { } }")
                .newer("package t; public class Api { private static void m() { } }")
                .consumer("package c; public class User { void use() { t.Api.m(); } }")
                .findings(), FindingCode.ILLEGAL_ACCESS);
        assertError(finding, "java.lang.IllegalAccessError");
        assertTrue(finding.message().contains("private"), finding.message());
    }

    @Test
    void methodBecamePackagePrivate() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static void m() { } }")
                .newer("package t; public class Api { static void m() { } }")
                .consumer("package c; public class User { void use() { t.Api.m(); } }")
                .findings(), FindingCode.ILLEGAL_ACCESS);
        assertTrue(finding.message().contains("package-private"), finding.message());
    }

    @Test
    void methodBecameProtectedForNonSubclass() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static void m() { } }")
                .newer("package t; public class Api { protected static void m() { } }")
                .consumer("package c; public class User { void use() { t.Api.m(); } }")
                .findings(), FindingCode.ILLEGAL_ACCESS);
        assertTrue(finding.message().contains("protected"), finding.message());
    }

    @Test
    void methodBecameProtectedForSubclassIsFine() {
        assertNone(new Scenario(dir)
                .old("package t; public class Api { public void m() { } }")
                .newer("package t; public class Api { protected void m() { } }")
                .consumer("package c; public class Sub extends t.Api { void use() { m(); } }")
                .findings());
    }

    @Test
    void classBecamePackagePrivate() {
        final List<Finding> findings = new Scenario(dir)
                .old("package t; public class Hidden { public static void m() { } }")
                .newer("package t; class Hidden { public static void m() { } }")
                .consumer("package c; public class User { void use() { t.Hidden.m(); } }")
                .findings();
        final Finding finding = single(findings, FindingCode.ILLEGAL_ACCESS);
        assertTrue(finding.message().contains("not public"), finding.message());
    }

    @Test
    void fieldBecameFinalWithConsumerWrite() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static int limit; }")
                .newer("package t; public class Api { public static final int limit = compute();"
                        + " static int compute() { return 3; } }")
                .consumer("package c; public class User { void use() { t.Api.limit = 5; } }")
                .findings(), FindingCode.FINAL_FIELD_WRITE);
        assertError(finding, "java.lang.IllegalAccessError");
    }

    @Test
    void fieldBecameFinalWithOnlyReadsIsFine() {
        assertNone(new Scenario(dir)
                .old("package t; public class Api { public static int limit; }")
                .newer("package t; public class Api { public static final int limit = compute();"
                        + " static int compute() { return 3; } }")
                .consumer("package c; public class User { int use() { return t.Api.limit; } }")
                .findings());
    }

    @Test
    void classBecameAbstractWithConsumerNew() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Shape { }")
                .newer("package t; public abstract class Shape { }")
                .consumer("package c; public class User { Object use() { return new t.Shape(); } }")
                .findings(), FindingCode.ABSTRACT_INSTANTIATION);
        assertError(finding, "java.lang.InstantiationError");
    }

    @Test
    void superclassBecameInterface() {
        final List<Finding> findings = new Scenario(dir)
                .old("package t; public class Base { }")
                .newer("package t; public interface Base { }")
                .consumer("package c; public class Sub extends t.Base { }")
                .findings();
        final Finding finding = single(findings, FindingCode.CLASS_INTERFACE_MISMATCH, "t/Base");
        assertError(finding, "java.lang.IncompatibleClassChangeError");
        assertEquals(null, finding.consumerMethod());
    }

    @Test
    void implementedInterfaceBecameClass() {
        single(new Scenario(dir)
                .old("package t; public interface Marker { }")
                .newer("package t; public class Marker { }")
                .consumer("package c; public class Impl implements t.Marker { }")
                .findings(), FindingCode.CLASS_INTERFACE_MISMATCH, "t/Marker");
    }

    @Test
    void methodMovedToSuperclassIsNotReported() {
        assertNone(new Scenario(dir)
                .old("package t; public class Base { }",
                        "package t; public class Api extends Base { public void m() { } public int f; }")
                .newer("package t; public class Base { public void m() { } public int f; }",
                        "package t; public class Api extends Base { }")
                .consumer("package c; public class User { int use(t.Api api) { api.m(); return api.f; } }")
                .findings());
    }

    @Test
    void inheritedMemberCallThroughConsumerSubclass() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Base { public void m() { } }")
                .newer("package t; public class Base { }")
                .consumer("package c; public class Sub extends t.Base { }",
                        "package c; public class User { void use(Sub sub) { sub.m(); } }")
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("c/Sub.m ()V", finding.targetMember());
        assertEquals("target", finding.targetArtifact());
    }

    @Test
    void unchangedTargetHasNoFindings() {
        final String api = """
                package t;
                public class Api extends java.util.ArrayList<String> implements Runnable {
                    public static int value;
                    protected int prot;
                    public void run() { }
                    public static Api create() { return new Api(); }
                }
                """;
        assertClean(new Scenario(dir)
                .both(api)
                .consumer("""
                        package c;
                        public class User extends t.Api {
                            void use() {
                                t.Api api = t.Api.create();
                                api.run();
                                api.add("x");
                                t.Api.value++;
                                prot = 2;
                                Runnable r = api;
                                r.run();
                            }
                        }
                        """)
                .run());
    }

    @Test
    void memberRemovedFromTargetClassExtendingPlatformClass() {
        final Scenario scenario = new Scenario(dir)
                .platform("package p; public class PBase { public void pm() { } }")
                .old("package t; public class Api extends p.PBase { public void extra() { } }")
                .newer("package t; public class Api extends p.PBase { }")
                .consumer("package c; public class User { void use(t.Api api) { api.extra(); api.pm(); } }");
        final Finding withPlatform = single(scenario.findings(), FindingCode.MISSING_METHOD);
        assertEquals(Severity.ERROR, withPlatform.severity());

        final Scenario withoutPlatform = new Scenario(dir.resolve("no-platform"))
                .platform("package p; public class PBase { public void pm() { } }")
                .old("package t; public class Api extends p.PBase { public void extra() { } }")
                .newer("package t; public class Api extends p.PBase { }")
                .consumer("package c; public class User { void use(t.Api api) { api.extra(); api.pm(); } }")
                .withoutPlatformOption();
        final Finding unknown = single(withoutPlatform.findings(), FindingCode.PLATFORM_UNKNOWN);
        assertEquals(Severity.WARNING, unknown.severity());
        assertEquals("t/Api.extra ()V", unknown.targetMember());
        assertTrue(unknown.message().contains("p/PBase"), unknown.message());
    }

    @Test
    void platformMemberStillThereIsFine() {
        assertNone(new Scenario(dir)
                .platform("package p; public class PBase { public void pm() { } }")
                .old("package t; public class Api extends p.PBase { public void extra() { } }")
                .newer("package t; public class Api extends p.PBase { public void extra() { } public void more() { } }")
                .consumer("package c; public class User { void use(t.Api api) { api.extra(); api.pm(); } }")
                .findings());
    }
}
