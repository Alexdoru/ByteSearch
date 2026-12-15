package bytesearch.analysis;

import bytesearch.core.load.UsageException;
import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Report;
import bytesearch.report.Severity;
import bytesearch.support.Asm;
import bytesearch.support.Fixture;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.Opcodes;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static bytesearch.support.Findings.assertClean;
import static bytesearch.support.Findings.assertNone;
import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckLinkageTest {

    private static final String OLD_API = "package t; public class Api { public static void gone() { } public static void kept() { } }";
    private static final String NEW_API = "package t; public class Api { public static void kept() { } }";

    @TempDir
    Path dir;

    private Scenario preexistingScenario() {
        return new Scenario(dir)
                .stub("package lib; public class Missing { public static void call() { } }")
                .old(OLD_API)
                .newer(OLD_API)
                .consumer("package c; public class User { void use() { lib.Missing.call(); t.Api.kept(); } }")
                .consumerClass("c/Raw", Asm.classWithRun("c/Raw", Opcodes.V1_8,
                        mv -> mv.visitMethodInsn(Opcodes.INVOKESTATIC, "t/Api", "neverExisted", "()V", false)));
    }

    @Test
    void sameProblemFromSeveralMethodsCountsOnce() {
        final Report report = new Scenario(dir)
                .old(OLD_API)
                .newer(NEW_API)
                .consumer("package c; public class User { void a() { t.Api.gone(); } void b() { t.Api.gone(); } }",
                        "package c; public class Other { void c() { t.Api.gone(); t.Api.kept(); } }")
                .run();
        assertEquals(3, report.findings().size());
        assertEquals(1, report.counts().errors());
    }

    @Test
    void preexistingBreakageIsCountedButNotListed() {
        final Report report = preexistingScenario().run();
        assertNone(report.findings());
        assertEquals(2, report.counts().preexisting());
    }

    @Test
    void preexistingBreakageIsListedWithShowPreexisting() {
        final Report report = preexistingScenario().options(b -> b.showPreexisting(true)).run();
        assertEquals(0, report.counts().errors());
        assertTrue(report.findings().stream().allMatch(f -> f.preexisting() && f.severity() == Severity.INFO));
        final Finding unknown = single(report.findings(), FindingCode.PLATFORM_UNKNOWN, "lib/Missing.call ()V");
        assertEquals("c/User", unknown.consumerClass());
        final Finding missing = single(report.findings(), FindingCode.MISSING_METHOD, "t/Api.neverExisted ()V");
        assertEquals("c/Raw", missing.consumerClass());
    }

    @Test
    void identicalOldAndNewYieldNoFindings() {
        final Scenario scenario = new Scenario(dir)
                .old(OLD_API)
                .newer(NEW_API)
                .consumer("package c; public class User { void use() { t.Api.gone(); t.Api.kept(); } }");
        final LinkageOptions options = scenario.baseOptions()
                .newJars(List.of(scenario.oldJar().toString()))
                .oldJars(List.of(scenario.oldJar().toString()))
                .build();
        assertClean(scenario.run(options));
    }

    @Test
    void explicitOldJarIsUsedInsteadOfTheClasspathVersion() {
        final Scenario scenario = new Scenario(dir)
                .old(OLD_API)
                .newer(NEW_API)
                .consumer("package c; public class User { void use() { t.Api.gone(); } }");
        final LinkageOptions options = scenario.baseOptions()
                .oldJars(List.of(scenario.newJar().toString()))
                .build();
        final Report report = scenario.run(options);
        assertNone(report.findings());
        assertEquals(1, report.counts().preexisting());
    }

    @Test
    void sameProblemOnSeveralLinesIsOneFinding() {
        final Finding finding = single(new Scenario(dir)
                .old(OLD_API)
                .newer(NEW_API)
                .consumer("""
                        package c;
                        public class User {
                            void use() {
                                t.Api.gone();
                                t.Api.kept();
                                t.Api.gone();
                                t.Api.gone();
                            }
                        }
                        """)
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals(List.of(4, 6, 7), finding.lines());
    }

    @Test
    void targetDetectionFailsWithoutEnoughOverlap() {
        final Scenario scenario = new Scenario(dir)
                .old("package t; public class Api { }", "package t; public class Other { }",
                        "package t; public class Third { }")
                .newer("package t; public class Api { }", "package u; public class New1 { }",
                        "package u; public class New2 { }")
                .consumer("package c; public class User { }");
        final UsageException error = assertThrows(UsageException.class, scenario::run);
        assertTrue(error.getMessage().contains("--target"), error.getMessage());
        assertNone(scenario.run(scenario.baseOptions().targets(List.of("target")).build()).findings());
    }

    @Test
    void unknownTargetNameIsAUsageError() {
        final Scenario scenario = new Scenario(dir).both(OLD_API).consumer("package c; public class User { }");
        assertThrows(UsageException.class,
                () -> scenario.run(scenario.baseOptions().targets(List.of("nope")).build()));
    }

    @Test
    void skippingUntouchedReferencesIsEquivalentToEvaluatingEverything() {
        final Scenario scenario = new Scenario(dir)
                .stub("package lib; public class Missing { public static void call() { } }")
                .old("package t; public class Base { public void m() { } public static int f; }",
                        "package t; public class Api extends Base { public static void gone() { } }",
                        "package t; public interface Callback { void call(String s); }")
                .newer("package t; public class Base { public static int f; }",
                        "package t; public class Api extends Base { }",
                        "package t; public interface Callback { void invoke(String s); }")
                .consumer("""
                        package c;
                        public class User extends t.Api {
                            Object use() {
                                t.Api.gone();
                                m();
                                lib.Missing.call();
                                Runnable r = t.Api::gone;
                                t.Callback cb = s -> { };
                                return String.valueOf(t.Base.f) + r + cb + new java.util.ArrayList<String>();
                            }
                        }
                        """);
        final Report skipping = scenario.run(scenario.baseOptions().showPreexisting(true).build());
        final Report full = scenario.run(scenario.baseOptions().showPreexisting(true).skipUntouched(false).build());
        assertTrue(skipping.findings().size() >= 4, skipping.findings().toString());
        assertEquals(full.findings(), skipping.findings());
        assertEquals(full.counts(), skipping.counts());
    }

    @Test
    void ignoredPackagesAreNotCheckedAsConsumers() {
        final Scenario scenario = new Scenario(dir)
                .old(OLD_API)
                .newer(NEW_API)
                .consumer("package c.shaded; public class Copy { void use() { t.Api.gone(); } }",
                        "package c; public class User { void use() { t.Api.gone(); } }");
        assertEquals(2, scenario.findings().size());
        final List<Finding> filtered = scenario.run(scenario.baseOptions()
                .ignorePackages(List.of("c.shaded")).build()).findings();
        assertEquals("c/User", single(filtered, FindingCode.MISSING_METHOD).consumerClass());
    }

    @Test
    void showDuplicateLogsDuplicatePackages() throws Exception {
        final Scenario scenario = new Scenario(dir)
                .old(OLD_API)
                .newer(OLD_API)
                .consumer("package shared; public class Util { }");
        Files.copy(scenario.classpathDir().resolve("consumer.jar"), scenario.classpathDir().resolve("other.jar"));
        scenario.run(scenario.baseOptions().showDuplicates(true).build());
        assertTrue(scenario.log().contains("shared/ in 2 artifacts: consumer, other"), scenario.log());
    }

    @Test
    void nestedConsumerJarsAreChecked() throws Exception {
        final Scenario scenario = new Scenario(dir)
                .old(OLD_API)
                .newer(NEW_API)
                .consumer("package c; public class User { void use() { t.Api.gone(); } }");
        final Path consumerJar = scenario.classpathDir().resolve("consumer.jar");
        final Map<String, byte[]> outer = new LinkedHashMap<>();
        outer.put("META-INF/jars/consumer.jar", Files.readAllBytes(consumerJar));
        Files.delete(consumerJar);
        Fixture.writeJar(scenario.classpathDir().resolve("bundle.jar"), outer);
        final Report report = scenario.run();
        final Finding finding = single(report.findings(), FindingCode.MISSING_METHOD);
        assertEquals("consumer", finding.consumerArtifact());
        assertTrue(report.inputs().stream().anyMatch(i -> i.origin().equals("bundle.jar!/META-INF/jars/consumer.jar")));
    }

    @Test
    void targetVersionWinsOverStaleCopiesOnTheClasspath() throws Exception {
        final Scenario scenario = new Scenario(dir)
                .old(OLD_API)
                .newer(NEW_API)
                .consumer("package c; public class User { void use() { t.Api.gone(); } }");
        Files.copy(scenario.oldJar(), scenario.classpathDir().resolve("zz-shaded-copy.jar"));
        final Report report = scenario.run(scenario.baseOptions().targets(List.of("target")).build());
        single(report.findings(), FindingCode.MISSING_METHOD);
    }

    @Test
    void unparseableClassesBecomeDiagnostics() throws Exception {
        final Scenario scenario = new Scenario(dir)
                .old(OLD_API)
                .newer(NEW_API)
                .consumer("package c; public class User { void use() { t.Api.gone(); } }");
        final Map<String, byte[]> broken = Map.of("c/Broken.class", new byte[] {1, 2, 3});
        Fixture.writeJar(scenario.classpathDir().resolve("broken.jar"), broken);
        final Report report = scenario.run();
        single(report.findings(), FindingCode.MISSING_METHOD);
        assertTrue(report.diagnostics().stream().anyMatch(d -> d.contains("broken.jar!/c/Broken.class")),
                report.diagnostics().toString());
    }
}
