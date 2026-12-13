package bytesearch.analysis;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;
import bytesearch.support.MixinStubs;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static bytesearch.support.Findings.assertClean;
import static bytesearch.support.Findings.assertError;
import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A4.5. */
class MixinTest {

    private static final String MACHINE = """
            package t;
            public class Machine {
                private int energy;
                protected String label;
                public void tick() {
                    helper();
                    helper();
                    energy = energy + 1;
                    Object o = new StringBuilder();
                }
                void helper() { }
                private int compute(int x) { return x; }
                public static Machine create() { return new Machine(); }
                public Machine() { }
                Machine(String s) { }
            }
            """;

    @TempDir
    Path dir;

    private Scenario scenario(String newMachine, String... mixins) {
        return new Scenario(dir)
                .stub(MixinStubs.SOURCES)
                .old(MACHINE)
                .newer(newMachine)
                .consumer(mixins)
                .options(b -> b.mixins(true));
    }

    @Test
    void targetClassRemoved() {
        final List<Finding> findings = new Scenario(dir)
                .stub(MixinStubs.SOURCES)
                .old(MACHINE, "package t; public class Keep { }")
                .newer("package t; public class Keep { }")
                .consumer("""
                        package c;
                        @org.spongepowered.asm.mixin.Mixin(t.Machine.class)
                        public class MachineMixin { }
                        """, """
                        package c;
                        @org.spongepowered.asm.mixin.Pseudo
                        @org.spongepowered.asm.mixin.Mixin(targets = "t.Machine")
                        public class PseudoMixin { }
                        """)
                .options(b -> b.mixins(true).targets(List.of("target")))
                .findings();
        final List<Finding> missing = findings.stream()
                .filter(f -> f.code() == FindingCode.MIXIN_TARGET_MISSING).toList();
        assertEquals(2, missing.size(), findings.toString());
        final Finding error = missing.stream().filter(f -> f.consumerClass().equals("c/MachineMixin")).findFirst()
                .orElseThrow();
        assertEquals(Severity.ERROR, error.severity());
        assertEquals("org.spongepowered.asm.mixin.transformer.throwables.InvalidMixinException",
                error.expectedRuntimeError());
        final Finding pseudo = missing.stream().filter(f -> f.consumerClass().equals("c/PseudoMixin")).findFirst()
                .orElseThrow();
        assertEquals(Severity.WARNING, pseudo.severity());
    }

    @Test
    void shadowFieldAndMethodRemoved() {
        final List<Finding> findings = scenario(MACHINE.replace("private int energy;", "private long energy;")
                        .replace("energy = energy + 1;", "energy = energy + 1L;")
                        .replace("private int compute(int x) { return x; }", ""),
                """
                package c;
                import org.spongepowered.asm.mixin.*;
                @Mixin(t.Machine.class)
                public abstract class MachineMixin {
                    @Shadow private int energy;
                    @Shadow private int compute(int x) { return 0; }
                    @Shadow protected String label;
                }
                """).findings();
        final Finding field = single(findings, FindingCode.MIXIN_SHADOW_MISSING, "t/Machine.energy I");
        assertEquals("energy", field.consumerMethod().substring(0, 6));
        single(findings, FindingCode.MIXIN_SHADOW_MISSING, "t/Machine.compute (I)I");
        assertEquals(2, findings.size(), findings.toString());
    }

    @Test
    void shadowPrefixAndAliases() {
        final List<Finding> findings = scenario(MACHINE.replace("void helper() { }", "void helperRenamed() { }")
                        .replace("helper();", "helperRenamed();"),
                """
                package c;
                import org.spongepowered.asm.mixin.*;
                @Mixin(t.Machine.class)
                public abstract class MachineMixin {
                    @Shadow abstract void shadow$helper();
                    @Shadow(aliases = "helperRenamed") abstract void helper();
                    @Shadow(prefix = "my$") abstract void my$tick();
                }
                """).findings();
        final Finding finding = single(findings, FindingCode.MIXIN_SHADOW_MISSING);
        assertEquals("shadow$helper()V", finding.consumerMethod());
    }

    @Test
    void shadowedMethodMovedToSuperclassIsFine() {
        assertClean(new Scenario(dir)
                .stub(MixinStubs.SOURCES)
                .old("package t; public class Base { }",
                        "package t; public class Machine extends Base { protected void helper() { } }")
                .newer("package t; public class Base { protected void helper() { } }",
                        "package t; public class Machine extends Base { }")
                .consumer("""
                        package c;
                        import org.spongepowered.asm.mixin.*;
                        @Mixin(t.Machine.class)
                        public abstract class MachineMixin { @Shadow protected abstract void helper(); }
                        """)
                .options(b -> b.mixins(true))
                .run());
    }

    @Test
    void overwriteTargetRemoved() {
        final Finding finding = single(scenario(MACHINE.replace("void helper() { }", "")
                        .replace("helper();", ""),
                """
                package c;
                import org.spongepowered.asm.mixin.*;
                @Mixin(t.Machine.class)
                public abstract class MachineMixin { @Overwrite void helper() { } }
                """).findings(), FindingCode.MIXIN_OVERWRITE_MISSING);
        assertError(finding, "org.spongepowered.asm.mixin.transformer.throwables.InvalidMixinException");
    }

    @Test
    void accessorsAndInvokers() {
        final String newMachine = MACHINE.replace("protected String label;", "protected Object label;")
                .replace("private int energy;", "private int power;")
                .replace("energy = energy + 1;", "power = power + 1;")
                .replace("private int compute(int x) { return x; }", "")
                .replace("Machine(String s) { }", "");
        final List<Finding> findings = scenario(newMachine, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.gen.*;
                @Mixin(t.Machine.class)
                public interface MachineAccessor {
                    @Accessor int getEnergy();
                    @Accessor("label") String fetchLabel();
                    @Invoker int callCompute(int x);
                    @Invoker("<init>") static t.Machine make(String s) { throw new AssertionError(); }
                    @Invoker static t.Machine invokeCreate() { throw new AssertionError(); }
                }
                """).findings();
        assertTrue(findings.stream().allMatch(f -> f.code() == FindingCode.MIXIN_ACCESSOR_MISSING), findings.toString());
        assertEquals(4, findings.size(), findings.toString());
        final Finding label = findings.stream().filter(f -> f.consumerMethod().startsWith("fetchLabel"))
                .findFirst().orElseThrow();
        assertTrue(label.message().contains("incompatible"), label.message());
        assertEquals("org.spongepowered.asm.mixin.gen.throwables.InvalidAccessorException",
                label.expectedRuntimeError());
    }

    @Test
    void injectorSelectorNoLongerMatches() {
        final String renamed = MACHINE.replace("public void tick()", "public void update()");
        final Finding finding = single(scenario(renamed, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick()V", at = @At("HEAD")) void onTick(CallbackInfo ci) { }
                }
                """).findings(), FindingCode.MIXIN_SELECTOR_NO_MATCH);
        assertError(finding, "org.spongepowered.asm.mixin.injection.throwables.InvalidInjectionException");
        assertEquals("onTick(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                finding.consumerMethod());
    }

    @Test
    void injectorWithRequireZeroIsAWarning() {
        final String renamed = MACHINE.replace("public void tick()", "public void update()");
        final Finding finding = single(scenario(renamed, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At("HEAD"), require = 0) void onTick(CallbackInfo ci) { }
                }
                """).findings(), FindingCode.MIXIN_SELECTOR_NO_MATCH);
        assertEquals(Severity.WARNING, finding.severity());
        assertNull(finding.expectedRuntimeError());
    }

    @Test
    void descSelectorNoLongerMatches() {
        single(scenario(MACHINE.replace("public void tick()", "public void tick(int speed)"), """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(target = @Desc("tick"), at = @At("HEAD")) void onTick(CallbackInfo ci) { }
                }
                """).findings(), FindingCode.MIXIN_SELECTOR_NO_MATCH);
    }

    @Test
    void atInvokeRemovedFromTargetMethodBody() {
        final String refactored = MACHINE.replace("helper();\n        helper();\n", "");
        final List<Finding> findings = scenario(refactored, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V"))
                    void beforeHelper(CallbackInfo ci) { }
                }
                """).findings();
        final Finding finding = single(findings, FindingCode.MIXIN_AT_NO_MATCH);
        assertEquals("Lt/Machine;helper()V", finding.targetMember());
        assertTrue(finding.message().contains("t/Machine.tick()V"), finding.message());
        assertEquals(1, findings.size(), findings.toString());
    }

    @Test
    void atOrdinalBeyondTheRemainingCalls() {
        final String oneCall = MACHINE.replace("helper();\n        helper();\n", "helper();\n");
        single(scenario(oneCall, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V", ordinal = 1))
                    void secondHelper(CallbackInfo ci) { }
                }
                """).findings(), FindingCode.MIXIN_AT_NO_MATCH);
    }

    @Test
    void atTargetMemberRemovedIsAlsoResolvedLikeAReference() {
        final String removed = MACHINE.replace("helper();\n        helper();\n", "").replace("void helper() { }", "");
        final List<Finding> findings = scenario(removed, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V"))
                    void beforeHelper(CallbackInfo ci) { }
                }
                """).findings();
        single(findings, FindingCode.MIXIN_AT_NO_MATCH);
        final Finding missing = single(findings, FindingCode.MISSING_METHOD, "t/Machine.helper ()V");
        assertTrue(missing.message().contains("@At(\"INVOKE\""), missing.message());
    }

    @Test
    void atFieldAndNewAndWrapOperation() {
        final String changed = MACHINE.replace("energy = energy + 1;", "")
                .replace("Object o = new StringBuilder();", "");
        final List<Finding> findings = scenario(changed, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                import com.llamalad7.mixinextras.injector.wrapoperation.*;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At(value = "FIELD", target = "Lt/Machine;energy:I", opcode = 181))
                    void onWrite(CallbackInfo ci) { }
                    @Inject(method = "tick", at = @At(value = "NEW", target = "java/lang/StringBuilder"))
                    void onNew(CallbackInfo ci) { }
                    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V"))
                    void wrapHelper(t.Machine self, Operation<Void> original) { }
                }
                """).findings();
        assertEquals(2, findings.size(), findings.toString());
        assertTrue(findings.stream().allMatch(f -> f.code() == FindingCode.MIXIN_AT_NO_MATCH), findings.toString());
    }

    @Test
    void invalidSelectorIsAnInfoFinding() {
        final List<Finding> findings = scenario(MACHINE, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick(Lbroken", at = @At("HEAD")) void onTick(CallbackInfo ci) { }
                }
                """).options(b -> b.mixins(true).targets(List.of("target"))).run().findings();
        final Finding finding = single(findings, FindingCode.MIXIN_SELECTOR_INVALID);
        assertEquals(Severity.INFO, finding.severity());
    }

    @Test
    void unchangedMixinsHaveNoFindings() {
        assertClean(new Scenario(dir)
                .stub(MixinStubs.SOURCES)
                .both(MACHINE)
                .consumer("""
                        package c;
                        import org.spongepowered.asm.mixin.*;
                        import org.spongepowered.asm.mixin.gen.*;
                        import org.spongepowered.asm.mixin.injection.*;
                        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                        @Mixin(t.Machine.class)
                        public abstract class MachineMixin {
                            @Shadow private int energy;
                            @Shadow abstract void helper();
                            @Overwrite public void tick() { }
                            @Inject(method = "tick()V", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V",
                                    ordinal = 1)) void onTick(CallbackInfo ci) { }
                            @Redirect(method = "*", at = @At(value = "NEW", target = "()Ljava/lang/StringBuilder;"))
                            StringBuilder redirect() { return null; }
                        }
                        """, """
                        package c;
                        import org.spongepowered.asm.mixin.*;
                        import org.spongepowered.asm.mixin.gen.*;
                        @Mixin(t.Machine.class)
                        public interface MachineAccessor {
                            @Accessor int getEnergy();
                            @Accessor void setLabel(String label);
                            @Invoker int callCompute(int x);
                            @Invoker static t.Machine newMachine(String s) { throw new AssertionError(); }
                        }
                        """)
                .options(b -> b.mixins(true))
                .run());
    }

    @Test
    void mixinFindingsOnlyWithTheMixinsOption() {
        final String renamed = MACHINE.replace("public void tick()", "public void update()");
        final Scenario scenario = scenario(renamed, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At("HEAD")) void onTick(CallbackInfo ci) { }
                }
                """);
        single(scenario.findings(), FindingCode.MIXIN_SELECTOR_NO_MATCH);
        assertTrue(scenario.run(scenario.baseOptions().mixins(false).build()).findings().isEmpty());
    }

    @Test
    void registrationFromMixinConfigIsReported() {
        final Finding finding = single(scenario(MACHINE.replace("public void tick()", "public void update()"), """
                package c.mixins;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At("HEAD")) void onTick(CallbackInfo ci) { }
                }
                """).consumerResource("mixins.consumer.json", """
                { "package": "c.mixins", "mixins": [], "client": ["MachineMixin"] }
                """).findings(), FindingCode.MIXIN_SELECTOR_NO_MATCH);
        assertTrue(finding.message().contains("registered in mixins.consumer.json (client)"), finding.message());
    }

    @Test
    void targetsOwnMixinsIntoOtherArtifactsArePartOfTheOutgoingCheck() {
        final String dependency = "package d; public class Engine { protected int rpm; public void run() { } }";
        final String newerDependency = "package d; public class Engine { protected int rpm; protected int gear; "
                + "public void run() { } }";
        final String targetMixin = """
                package t.mixins;
                import org.spongepowered.asm.mixin.*;
                @Mixin(d.Engine.class)
                public abstract class EngineMixin { @Shadow protected int rpm; }
                """;
        final List<Finding> findings = new Scenario(dir)
                .stub(MixinStubs.SOURCES)
                .dependency(dependency)
                .newDependency(newerDependency)
                .old("package t; public class Api { }", targetMixin)
                .newer("package t; public class Api { }", targetMixin.replace("protected int rpm;",
                        "protected int rpm; @Shadow protected int gear;"))
                .consumer("package c; public class User { }")
                .options(b -> b.mixins(true))
                .findings();
        final Finding finding = single(findings, FindingCode.MIXIN_SHADOW_MISSING, "d/Engine.gear I");
        assertEquals("target", finding.consumerArtifact());
        assertEquals("dependency", finding.targetArtifact());
    }
}
