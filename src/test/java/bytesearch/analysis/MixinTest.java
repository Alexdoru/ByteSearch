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

    /** Machine as shipped: obfuscated member names, which mixins reach through the refmap. */
    private static final String OBFUSCATED_MACHINE = """
            package t;
            public class Machine {
                private int field_1_a;
                public void func_2_a() { func_3_a(); }
                void func_3_a() { }
                public void keep() { }
            }
            """;

    private static final String REFMAP = """
            {
              "mappings": {
                "c/MachineMixin": {
                  "tick": "Lt/Machine;func_2_a()V",
                  "Lt/Machine;helper()V": "Lt/Machine;func_3_a()V",
                  "Lt/Machine;renamed()V": "Lt/Machine;func_9_z()V"
                },
                "c/MachineAccessor": { "energy": "field_1_a:I" }
              },
              "data": { "searge": { "c/MachineMixin": { "keep": "Lt/Machine;func_8_y()V" } } }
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

    /** OLD and NEW are both the obfuscated Machine, so any problem found is pre-existing (and listed). */
    private Scenario refmapScenario(String... mixins) {
        return new Scenario(dir)
                .stub(MixinStubs.SOURCES)
                .both(OBFUSCATED_MACHINE)
                .consumer(mixins)
                .consumerResource("mixins.consumer.refmap.json", REFMAP)
                .options(b -> b.mixins(true).showPreexisting(true));
    }

    @Test
    void refmapRemapsSelectorsAtTargetsAndAccessors() {
        assertClean(refmapScenario("""
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V"))
                    void beforeHelper(CallbackInfo ci) { }
                    @Inject(method = "keep", at = @At("HEAD")) void onKeep(CallbackInfo ci) { }
                }
                """, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.gen.*;
                @Mixin(t.Machine.class)
                public interface MachineAccessor {
                    @Accessor int getEnergy();
                    @Accessor("energy") void setEnergy(int value);
                }
                """).run());
    }

    @Test
    void mixinRemapFalseIgnoresTheRefmap() {
        final Finding finding = single(refmapScenario("""
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(value = t.Machine.class, remap = false)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At("HEAD")) void onTick(CallbackInfo ci) { }
                }
                """).run().findings(), FindingCode.MIXIN_TARGET_METHOD_NOT_FOUND);
        assertTrue(finding.preexisting());
        assertTrue(finding.message().contains("selector \"tick\" matches no method"), finding.message());
    }

    @Test
    void explicitRemapOnAnInjectorOverridesTheMixin() {
        assertClean(refmapScenario("""
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(value = t.Machine.class, remap = false)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V"), remap = true)
                    void beforeHelper(CallbackInfo ci) { }
                }
                """).run());
    }

    @Test
    void atRemapFalseKeepsTheRawTarget() {
        final Finding finding = single(refmapScenario("""
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V", remap = false))
                    void beforeHelper(CallbackInfo ci) { }
                }
                """).run().findings(), FindingCode.MIXIN_AT_TARGET_NOT_FOUND, "Lt/Machine;helper()V");
        assertTrue(finding.preexisting());
    }

    @Test
    void whitespaceInSelectorsIsIgnored() {
        assertClean(new Scenario(dir)
                .stub(MixinStubs.SOURCES)
                .both(MACHINE)
                .consumer("""
                        package c;
                        import org.spongepowered.asm.mixin.*;
                        import org.spongepowered.asm.mixin.injection.*;
                        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                        @Mixin(t.Machine.class)
                        public class MachineMixin {
                            @Inject(method = " tick ()V", at = @At(value = "FIELD", target = "t/Machine.energy : I"))
                            void onEnergy(CallbackInfo ci) { }
                            @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper ()V"))
                            void beforeHelper(CallbackInfo ci) { }
                        }
                        """)
                .options(b -> b.mixins(true).showPreexisting(true))
                .run());
    }

    @Test
    void refmapLookupsIgnoreWhitespace() {
        assertClean(refmapScenario("""
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = " tick", at = @At(value = "INVOKE", target = "Lt/Machine; helper ()V"))
                    void beforeHelper(CallbackInfo ci) { }
                }
                """).run());
    }

    @Test
    void remappedStringsAreShownInMessages() {
        final List<Finding> findings = refmapScenario("""
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;renamed()V"))
                    void beforeRenamed(CallbackInfo ci) { }
                }
                """).run().findings();
        final Finding finding = single(findings, FindingCode.MIXIN_AT_TARGET_NOT_FOUND, "Lt/Machine;func_9_z()V");
        assertTrue(finding.message()
                        .contains("target = \"Lt/Machine;renamed()V\" (remapped to \"Lt/Machine;func_9_z()V\")"),
                finding.message());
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
                .filter(f -> f.code() == FindingCode.MIXIN_TARGET_CLASS_NOT_FOUND).toList();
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
        final Finding field = single(findings, FindingCode.MIXIN_SHADOW_TARGET_NOT_FOUND, "t/Machine.energy I");
        assertEquals("energy", field.consumerMethod().substring(0, 6));
        single(findings, FindingCode.MIXIN_SHADOW_TARGET_NOT_FOUND, "t/Machine.compute (I)I");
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
        final Finding finding = single(findings, FindingCode.MIXIN_SHADOW_TARGET_NOT_FOUND);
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
                """).findings(), FindingCode.MIXIN_OVERWRITE_TARGET_NOT_FOUND);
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
        assertTrue(findings.stream().allMatch(f -> f.code() == FindingCode.MIXIN_ACCESSOR_TARGET_NOT_FOUND), findings.toString());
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
                """).findings(), FindingCode.MIXIN_TARGET_METHOD_NOT_FOUND);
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
                """).findings(), FindingCode.MIXIN_TARGET_METHOD_NOT_FOUND);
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
                """).findings(), FindingCode.MIXIN_TARGET_METHOD_NOT_FOUND);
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
        final Finding finding = single(findings, FindingCode.MIXIN_AT_TARGET_NOT_FOUND);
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
                """).findings(), FindingCode.MIXIN_AT_TARGET_NOT_FOUND);
    }

    @Test
    void atTargetMemberRemovedIsOnlyReportedAsNoMatch() {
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
        assertEquals(1, findings.size(), findings.toString());
        single(findings, FindingCode.MIXIN_AT_TARGET_NOT_FOUND);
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
        assertTrue(findings.stream().allMatch(f -> f.code() == FindingCode.MIXIN_AT_TARGET_NOT_FOUND), findings.toString());
    }

    private static final String STRIPPED_TICK = MACHINE.replace("helper();\n        helper();\n", "")
            .replace("energy = energy + 1;", "").replace("Object o = new StringBuilder();", "");

    /** A mixin into Machine.tick() whose handler has the given annotations and injector attributes. */
    private static String expressionMixin(String mixinAttributes, String definitions, String injectorAttributes) {
        return """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                import com.llamalad7.mixinextras.expression.*;
                import com.llamalad7.mixinextras.sugar.Local;
                @Mixin(value = t.Machine.class%s)
                public class MachineMixin {
                    %s
                    @Expression("?")
                    @Inject(method = "tick", at = @At("MIXINEXTRAS:EXPRESSION")%s)
                    void onExpression(CallbackInfo ci) { }
                }
                """.formatted(mixinAttributes, definitions, injectorAttributes);
    }

    private static String expressionMixin(String definitions) {
        return expressionMixin("", definitions, "");
    }

    @Test
    void definitionsWhoseReferenceIsGone() {
        final List<Finding> findings = scenario(STRIPPED_TICK, expressionMixin("""
                @Definition(id = "helper", method = "Lt/Machine;helper()V")
                @Definition(id = "energy", field = "Lt/Machine;energy:I")
                @Definition(id = "Builder", type = StringBuilder.class)
                """)).findings();
        assertEquals(3, findings.size(), findings.toString());
        assertTrue(findings.stream().allMatch(f -> f.code() == FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND
                && f.severity() == Severity.ERROR), findings.toString());
        single(findings, FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND, "Lt/Machine;helper()V");
        single(findings, FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND, "java/lang/StringBuilder");
        final Finding field = single(findings, FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND, "Lt/Machine;energy:I");
        assertEquals("@Definition \"energy\": field \"Lt/Machine;energy:I\" matches no instruction in t/Machine.tick()V",
                field.message());
        assertEquals("org.spongepowered.asm.mixin.injection.throwables.InvalidInjectionException",
                field.expectedRuntimeError());
    }

    @Test
    void singleDefinitionIsReadWithoutItsContainer() {
        single(scenario(STRIPPED_TICK, expressionMixin(
                "@Definition(id = \"helper\", method = \"Lt/Machine;helper()V\")")).findings(),
                FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND, "Lt/Machine;helper()V");
    }

    @Test
    void definitionsMatchMethodAndConstructorReferences() {
        final String references = STRIPPED_TICK.replace("public void tick() {", """
                public void tick() {
                    Runnable r = this::helper;
                    java.util.function.Supplier<Object> s = StringBuilder::new;
                """);
        assertClean(scenario(references, expressionMixin("""
                @Definition(id = "helper", method = "Lt/Machine;helper()V")
                @Definition(id = "Builder", type = StringBuilder.class)
                """)).run());
    }

    @Test
    void definitionValuesWithTheSameIdAreAlternatives() {
        assertClean(scenario(MACHINE.replace("energy = energy + 1;", ""), expressionMixin("""
                @Definition(id = "a", field = "Lt/Machine;energy:I")
                @Definition(id = "a", method = "Lt/Machine;helper()V")
                @Definition(id = "b", method = {"Lt/Machine;gone()V", "Lt/Machine;helper()V"})
                """)).run());
    }

    @Test
    void undecidableDefinitionsAreNotReported() {
        assertClean(scenario(STRIPPED_TICK, expressionMixin("""
                @Definition(id = "a", field = "Lt/Machine;energy:I", local = @Local(type = int.class))
                @Definition(id = "b", method = "Lt/Machine;helper()V", type = int.class)
                """)).run());
    }

    @Test
    void invalidDefinitionSelectorIsAnInfoFinding() {
        final Finding finding = single(scenario(STRIPPED_TICK, expressionMixin("""
                @Definition(id = "a", method = {"helper(Lbroken", "Lt/Machine;helper()V"})
                """)).findings(), FindingCode.MIXIN_SELECTOR_INVALID);
        assertEquals(Severity.INFO, finding.severity());
    }

    @Test
    void definitionWithRequireZeroIsAWarning() {
        final Finding finding = single(scenario(STRIPPED_TICK, expressionMixin("",
                "@Definition(id = \"helper\", method = \"Lt/Machine;helper()V\")", ", require = 0")).findings(),
                FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND);
        assertEquals(Severity.WARNING, finding.severity());
    }

    @Test
    void definitionsOfDynamicHandlersAreNotReported() {
        assertClean(scenario(STRIPPED_TICK, expressionMixin(
                "@Dynamic @Definition(id = \"helper\", method = \"Lt/Machine;helper()V\")")).run());
    }

    @Test
    void definitionsAreRemapped() {
        final String definition = "@Definition(id = \"helper\", method = \"Lt/Machine;helper()V\")";
        assertClean(refmapScenario(expressionMixin(definition)).run());
        assertClean(refmapScenario(expressionMixin(", remap = false", definition, ", remap = true")).run());
    }

    @Test
    void definitionRemapFalseKeepsTheRawSelector() {
        final Finding finding = single(refmapScenario(expressionMixin(
                "@Definition(id = \"helper\", method = \"Lt/Machine;helper()V\", remap = false)")).run().findings(),
                FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND, "Lt/Machine;helper()V");
        assertTrue(finding.preexisting());
    }

    @Test
    void dynamicMembersHaveNoTargetNotFoundFindings() {
        assertClean(new Scenario(dir)
                .stub(MixinStubs.SOURCES)
                .old(MACHINE)
                .newer(MACHINE.replace("helper();\n        helper();\n", "").replace("private int energy;", "")
                        .replace("energy = energy + 1;", ""))
                .consumer("""
                        package c;
                        import org.spongepowered.asm.mixin.*;
                        import org.spongepowered.asm.mixin.injection.*;
                        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                        @Mixin(t.Machine.class)
                        public abstract class MachineMixin {
                            @Dynamic("added by another mixin") @Shadow private int energy;
                            @Dynamic @Shadow abstract void added();
                            @Dynamic @Overwrite void addedToo() { }
                            @Dynamic @Inject(method = "addedAtRuntime", at = @At("HEAD"))
                            void onAdded(CallbackInfo ci) { }
                            @Dynamic @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lt/Machine;helper()V"))
                            void beforeHelper(CallbackInfo ci) { }
                        }
                        """, """
                        package c;
                        import org.spongepowered.asm.mixin.*;
                        import org.spongepowered.asm.mixin.gen.*;
                        @Mixin(t.Machine.class)
                        public interface MachineAccessor {
                            @Dynamic @Accessor int getEnergy();
                            @Dynamic @Invoker void callAdded();
                        }
                        """)
                .options(b -> b.mixins(true).showPreexisting(true))
                .run());
    }

    @Test
    void dynamicInjectorsStillReportInvalidSelectors() {
        final List<Finding> findings = scenario(MACHINE, """
                package c;
                import org.spongepowered.asm.mixin.*;
                import org.spongepowered.asm.mixin.injection.*;
                import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
                @Mixin(t.Machine.class)
                public class MachineMixin {
                    @Dynamic @Inject(method = "tick(Lbroken", at = @At("HEAD")) void onTick(CallbackInfo ci) { }
                }
                """).options(b -> b.mixins(true).targets(List.of("target"))).run().findings();
        single(findings, FindingCode.MIXIN_SELECTOR_INVALID);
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
        single(scenario.findings(), FindingCode.MIXIN_TARGET_METHOD_NOT_FOUND);
        assertTrue(scenario.run(scenario.baseOptions().mixins(false).build()).findings().isEmpty());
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
        final Finding finding = single(findings, FindingCode.MIXIN_SHADOW_TARGET_NOT_FOUND, "d/Engine.gear I");
        assertEquals("target", finding.consumerArtifact());
        assertEquals("dependency", finding.targetArtifact());
    }
}
