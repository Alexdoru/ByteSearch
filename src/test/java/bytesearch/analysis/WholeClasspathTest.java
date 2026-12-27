package bytesearch.analysis;

import bytesearch.core.load.UsageException;
import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Report;
import bytesearch.report.Severity;
import bytesearch.support.MixinStubs;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A4.8: --all checks the classpath against itself. */
class WholeClasspathTest {

    @TempDir
    Path dir;

    /** A classpath of the consumer and the NEW target, as if the new version had been released. */
    private Report runAll(Scenario scenario, boolean showUnknown) throws Exception {
        final Path classpath = dir.resolve("all");
        Files.createDirectories(classpath);
        Files.copy(scenario.classpathDir().resolve("consumer.jar"), classpath.resolve("consumer.jar"));
        Files.copy(scenario.newJar(), classpath.resolve("target.jar"));
        return scenario.run(LinkageOptions.builder()
                .all(true)
                .classpath(List.of(classpath.toString()))
                .showUnknown(showUnknown)
                .mixins(true)
                .build());
    }

    private Scenario scenario() {
        return new Scenario(dir)
                .stub("package lib; public class Elsewhere { public static void x() { } }")
                .stub(MixinStubs.SOURCES)
                .old("package t; public class Api { public static void gone() { } public static void kept() { } }",
                        "package t; public class Base { }",
                        "package t; public class Machine { public void tick() { } }")
                .newer("package t; public class Api { public static void kept() { } }",
                        "package t; public final class Base { }",
                        "package t; public class Machine { public void update() { } }")
                .consumer("""
                        package c;
                        public class User {
                            void use() {
                                t.Api.gone();
                                t.Api.kept();
                                lib.Elsewhere.x();
                                new t.Gone();
                            }
                        }
                        """,
                        "package c; public class Sub extends t.Base { }",
                        """
                        package c;
                        import org.spongepowered.asm.mixin.*;
                        import org.spongepowered.asm.mixin.injection.*;
                        @Mixin(t.Machine.class)
                        public class MachineMixin {
                            @Inject(method = "tick", at = @At("HEAD")) void onTick() { }
                        }
                        """)
                .stub("package t; public class Gone { }");
    }

    @Test
    void reportsEverythingAlreadyBroken() throws Exception {
        final Report report = runAll(scenario(), false);
        assertEquals("all", report.mode());
        final List<Finding> findings = report.findings();
        single(findings, FindingCode.MISSING_METHOD, "t/Api.gone ()V");
        single(findings, FindingCode.FINAL_CLASS_EXTENDED);
        single(findings, FindingCode.MIXIN_TARGET_METHOD_NOT_FOUND);
        assertTrue(findings.stream().anyMatch(f -> f.code() == FindingCode.MISSING_CLASS
                && f.targetMember().equals("t/Gone")), findings.toString());
        assertTrue(findings.stream().allMatch(f -> f.severity() == Severity.ERROR), findings.toString());
        assertEquals(0, report.counts().preexisting());
        assertTrue(report.counts().unknown() >= 1, "unknown: " + report.counts().unknown());
    }

    @Test
    void conflictingDefaultMethodsAreReported() throws Exception {
        final Scenario scenario = new Scenario(dir)
                .old("package t; public interface Service { }")
                .newer("package t; public interface Service { default void foo() { } }")
                .consumer("package c; public interface Other { default void foo() { } }",
                        "package c; public class Impl implements Other, t.Service { }");
        final Finding finding = single(runAll(scenario, false).findings(), FindingCode.DEFAULT_METHOD_CONFLICT);
        assertEquals("c/Impl", finding.consumerClass());
        assertEquals("c/Other.foo ()V", finding.targetMember());
    }

    @Test
    void unknownReferencesAreListedOnlyWithShowUnknown() throws Exception {
        final Report report = runAll(scenario(), true);
        final Finding unknown = single(report.findings(), FindingCode.PLATFORM_UNKNOWN, "lib/Elsewhere.x ()V");
        assertEquals(Severity.INFO, unknown.severity());
    }

    @Test
    void mixinAtTargetsAreOnlyMatchedAgainstTheTargetMethodNotResolved() throws Exception {
        final Scenario scenario = new Scenario(dir)
                .stub("package lib; public class Elsewhere { public static void x() { } }")
                .stub("package t; public class Gone { public static void y() { } }")
                .stub(MixinStubs.SOURCES)
                .both("package t; public class Machine { public void tick() { lib.Elsewhere.x(); t.Gone.y(); } }")
                .consumer("""
                        package c;
                        import org.spongepowered.asm.mixin.*;
                        import org.spongepowered.asm.mixin.injection.*;
                        @Mixin(t.Machine.class)
                        public class MachineMixin {
                            @Inject(method = "tick", at = @At(value = "INVOKE", target = "Llib/Elsewhere;x()V"))
                            void beforeX() { }
                            @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Gone;y()V"))
                            void beforeY() { }
                        }
                        """);
        final List<Finding> findings = runAll(scenario, true).findings();
        assertTrue(findings.stream().noneMatch(f -> f.consumerClass().equals("c/MachineMixin")), findings.toString());
    }

    @Test
    void allExcludesNewOldAndTarget() {
        final Scenario scenario = new Scenario(dir).both("package t; public class Api { }")
                .consumer("package c; public class User { }");
        assertThrows(UsageException.class, () -> scenario.run(scenario.baseOptions().all(true).build()));
    }
}
