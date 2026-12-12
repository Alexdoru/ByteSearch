package bytesearch.analysis;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.support.Asm;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.nio.file.Path;
import java.util.List;

import static bytesearch.support.Findings.assertClean;
import static bytesearch.support.Findings.assertError;
import static bytesearch.support.Findings.assertNone;
import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A3.3.1 / §A9: every invokedynamic case, each as its own test. */
class InvokeDynamicTest {

    private static final String BSM_DESC = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
            + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;";
    private static final String BSM_WITH_TYPE_DESC = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
            + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;";
    private static final String CONDY_BSM_DESC = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
            + "Ljava/lang/Class;)Ljava/lang/Object;";
    private static final String CONDY_WRAP_DESC = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
            + "Ljava/lang/Class;Ljava/lang/Object;)Ljava/lang/Object;";

    private static final String BOOT = """
            package t;
            import java.lang.invoke.*;
            public class Boot {
                public static CallSite bootstrap(MethodHandles.Lookup lookup, String name, MethodType type)
                        throws ReflectiveOperationException {
                    return new ConstantCallSite(lookup.findStatic(Boot.class, "impl", type));
                }
                public static CallSite typed(MethodHandles.Lookup lookup, String name, MethodType type,
                        MethodType extra) throws ReflectiveOperationException {
                    return bootstrap(lookup, name, type);
                }
                public static void impl() { }
            }
            """;

    private static final String CONSTS = """
            package t;
            import java.lang.invoke.*;
            public class Consts {
                public static Object make(MethodHandles.Lookup lookup, String name, Class<?> type) { return "x"; }
                public static Object wrap(MethodHandles.Lookup lookup, String name, Class<?> type, Object value) {
                    return value;
                }
            }
            """;

    private static final String CONSTS_WITHOUT_MAKE = """
            package t;
            import java.lang.invoke.*;
            public class Consts {
                public static Object wrap(MethodHandles.Lookup lookup, String name, Class<?> type, Object value) {
                    return value;
                }
            }
            """;

    @TempDir
    Path dir;

    @Test
    void lambdaBodyCallsRemovedMethod() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static void work() { } }")
                .newer("package t; public class Api { }")
                .consumer("package c; public class User { Runnable use() { return () -> t.Api.work(); } }")
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("DIRECT", finding.via());
        assertTrue(finding.consumerMethod().startsWith("lambda$"), finding.consumerMethod());
        assertError(finding, "java.lang.NoSuchMethodError");
    }

    @Test
    void staticMethodReferenceToRemovedMethod() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static void work() { } }")
                .newer("package t; public class Api { }")
                .consumer("package c; public class User { Runnable use() { return t.Api::work; } }")
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("INVOKEDYNAMIC", finding.via());
        assertEquals("use()Ljava/lang/Runnable;", finding.consumerMethod());
        assertError(finding, "java.lang.BootstrapMethodError: java.lang.NoSuchMethodError");
        assertTrue(finding.message().contains("via lambda / method reference"), finding.message());
    }

    @Test
    void staticMethodReferenceWithChangedDescriptor() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static String name(Object o) { return \"\"; } }")
                .newer("package t; public class Api { public static String name(String s) { return s; } }")
                .consumer("""
                        package c;
                        public class User {
                            java.util.function.Function<Object, String> use() { return t.Api::name; }
                        }
                        """)
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("t/Api.name (Ljava/lang/Object;)Ljava/lang/String;", finding.targetMember());
        assertEquals("descriptor changed from (Ljava/lang/Object;)Ljava/lang/String; to "
                + "(Ljava/lang/String;)Ljava/lang/String;", finding.hint());
    }

    @Test
    void instanceMethodReferenceToMethodThatBecameStatic() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public String label() { return \"\"; } }")
                .newer("package t; public class Api { public static String label() { return \"\"; } }")
                .consumer("""
                        package c;
                        public class User {
                            java.util.function.Function<t.Api, String> use() { return t.Api::label; }
                        }
                        """)
                .findings(), FindingCode.STATIC_MISMATCH);
        assertError(finding, "java.lang.BootstrapMethodError: java.lang.IncompatibleClassChangeError");
    }

    @Test
    void constructorReferenceToRemovedConstructor() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public Api() { } public Api(String s) { } }")
                .newer("package t; public class Api { public Api(String s) { } }")
                .consumer("""
                        package c;
                        public class User {
                            java.util.function.Supplier<t.Api> use() { return t.Api::new; }
                        }
                        """)
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("t/Api.<init> ()V", finding.targetMember());
        assertTrue(finding.message().startsWith("Constructor"), finding.message());
        assertError(finding, "java.lang.BootstrapMethodError: java.lang.NoSuchMethodError");
    }

    @Test
    void functionalInterfaceMethodRenamed() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public interface Callback { void call(String s); }")
                .newer("package t; public interface Callback { void invoke(String s); }")
                .consumer("package c; public class User { t.Callback use() { return s -> { }; } }")
                .findings(), FindingCode.LAMBDA_INTERFACE_MISMATCH);
        assertError(finding, "java.lang.AbstractMethodError");
        assertEquals("t/Callback.call (Ljava/lang/String;)V", finding.targetMember());
        assertTrue(finding.message().contains("via lambda / method reference"), finding.message());
    }

    @Test
    void functionalInterfaceMethodDescriptorChanged() {
        single(new Scenario(dir)
                .old("package t; public interface Callback { void call(String s); }")
                .newer("package t; public interface Callback { void call(Object o); }")
                .consumer("package c; public class User { t.Callback use() { return s -> { }; } }")
                .findings(), FindingCode.LAMBDA_INTERFACE_MISMATCH);
    }

    @Test
    void functionalInterfaceGainingSecondAbstractMethod() {
        final Finding finding = single(new Scenario(dir)
                .old("package t; public interface Callback { void call(String s); }")
                .newer("package t; public interface Callback { void call(String s); void close(); }")
                .consumer("package c; public class User { t.Callback use() { return s -> { }; } }")
                .findings(), FindingCode.LAMBDA_INTERFACE_MISMATCH);
        assertTrue(finding.message().contains("t/Callback.close ()V"), finding.message());
    }

    @Test
    void functionalInterfaceGainingDefaultMethodIsFine() {
        assertNone(new Scenario(dir)
                .old("package t; public interface Callback { void call(String s); }")
                .newer("package t; public interface Callback { void call(String s); default void close() { } }")
                .consumer("package c; public class User { t.Callback use() { return s -> { }; } }")
                .findings());
    }

    @Test
    void customBootstrapMethodRemoved() {
        final Finding finding = single(new Scenario(dir)
                .old(BOOT)
                .newer("package t; public class Boot { public static void impl() { } }")
                .consumerClass("c/Dyn", Asm.classWithRun("c/Dyn", Opcodes.V11, mv -> mv.visitInvokeDynamicInsn(
                        "impl", "()V", new Handle(Opcodes.H_INVOKESTATIC, "t/Boot", "bootstrap", BSM_DESC, false))))
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("t/Boot.bootstrap " + BSM_DESC, finding.targetMember());
        assertError(finding, "java.lang.BootstrapMethodError: java.lang.NoSuchMethodError");
        assertTrue(finding.message().contains("via invokedynamic bootstrap"), finding.message());
        assertEquals(List.of(Asm.FIRST_LINE), finding.lines());
    }

    @Test
    void customBootstrapMethodChanged() {
        final Finding finding = single(new Scenario(dir)
                .old(BOOT)
                .newer(BOOT.replace("MethodType type)\n", "MethodType type, String extra)\n")
                        .replace("return bootstrap(lookup, name, type);", "return bootstrap(lookup, name, type, \"\");"))
                .consumerClass("c/Dyn", Asm.classWithRun("c/Dyn", Opcodes.V11, mv -> mv.visitInvokeDynamicInsn(
                        "impl", "()V", new Handle(Opcodes.H_INVOKESTATIC, "t/Boot", "bootstrap", BSM_DESC, false))))
                .findings(), FindingCode.MISSING_METHOD);
        assertTrue(finding.hint().startsWith("descriptor changed from"), finding.hint());
    }

    @Test
    void methodTypeBootstrapArgumentReferencingRemovedClass() {
        final Finding finding = single(new Scenario(dir)
                .old(BOOT, "package t; public class Payload { }")
                .newer(BOOT)
                .consumerClass("c/Dyn", Asm.classWithRun("c/Dyn", Opcodes.V11, mv -> mv.visitInvokeDynamicInsn(
                        "impl", "()V", new Handle(Opcodes.H_INVOKESTATIC, "t/Boot", "typed", BSM_WITH_TYPE_DESC, false),
                        Type.getMethodType("(Lt/Payload;)V"))))
                .options(b -> b.targets(List.of("target")))
                .findings(), FindingCode.MISSING_CLASS, "t/Payload");
        assertEquals("INVOKEDYNAMIC", finding.via());
        assertError(finding, "java.lang.BootstrapMethodError: java.lang.NoClassDefFoundError");
    }

    @Test
    void constantDynamicWithRemovedBootstrap() {
        final ConstantDynamic condy = new ConstantDynamic("c", "Ljava/lang/Object;",
                new Handle(Opcodes.H_INVOKESTATIC, "t/Consts", "make", CONDY_BSM_DESC, false));
        final Finding finding = single(new Scenario(dir)
                .old(CONSTS)
                .newer(CONSTS_WITHOUT_MAKE)
                .consumerClass("c/Dyn", Asm.classWithRun("c/Dyn", Opcodes.V11, mv -> {
                    mv.visitLdcInsn(condy);
                    mv.visitInsn(Opcodes.POP);
                }))
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("CONSTANT_DYNAMIC", finding.via());
        assertError(finding, "java.lang.BootstrapMethodError: java.lang.NoSuchMethodError");
        assertTrue(finding.message().contains("via ConstantDynamic bootstrap"), finding.message());
    }

    @Test
    void nestedConstantDynamicWithRemovedBootstrap() {
        final ConstantDynamic inner = new ConstantDynamic("inner", "Ljava/lang/Object;",
                new Handle(Opcodes.H_INVOKESTATIC, "t/Consts", "make", CONDY_BSM_DESC, false));
        final ConstantDynamic outer = new ConstantDynamic("outer", "Ljava/lang/Object;",
                new Handle(Opcodes.H_INVOKESTATIC, "t/Consts", "wrap", CONDY_WRAP_DESC, false), inner);
        final Finding finding = single(new Scenario(dir)
                .old(CONSTS)
                .newer(CONSTS_WITHOUT_MAKE)
                .consumerClass("c/Dyn", Asm.classWithRun("c/Dyn", Opcodes.V11, mv -> {
                    mv.visitLdcInsn(outer);
                    mv.visitInsn(Opcodes.POP);
                }))
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("t/Consts.make " + CONDY_BSM_DESC, finding.targetMember());
    }

    @Test
    void constantDynamicInsideInvokedynamicArguments() {
        final ConstantDynamic condy = new ConstantDynamic("c", "Ljava/lang/Object;",
                new Handle(Opcodes.H_INVOKESTATIC, "t/Consts", "make", CONDY_BSM_DESC, false));
        final String bsmWithObject = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
                + "Ljava/lang/invoke/MethodType;Ljava/lang/Object;)Ljava/lang/invoke/CallSite;";
        final Finding finding = single(new Scenario(dir)
                .old(CONSTS)
                .newer(CONSTS_WITHOUT_MAKE)
                .consumerClass("c/Dyn", Asm.classWithRun("c/Dyn", Opcodes.V11, mv -> mv.visitInvokeDynamicInsn(
                        "x", "()V", new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/ConstantBootstraps",
                                "unused", bsmWithObject, false), condy)))
                .findings(), FindingCode.MISSING_METHOD, "t/Consts.make " + CONDY_BSM_DESC);
        assertEquals("CONSTANT_DYNAMIC", finding.via());
    }

    @Test
    void markerInterfaceOfSerializableLambdaRemoved() {
        final List<Finding> findings = new Scenario(dir)
                .old("package t; public interface Marker { }", "package t; public class Keep { }")
                .newer("package t; public class Keep { }")
                .consumer("package c; public class User { Runnable use() { return (Runnable & t.Marker) () -> { }; } }")
                .findings();
        final Finding finding = single(findings, FindingCode.MISSING_CLASS, "t/Marker");
        assertEquals("INVOKEDYNAMIC", finding.via());
    }

    @Test
    void unchangedLambdasMethodReferencesConcatAndRecordsHaveNoFindings() {
        final String api = """
                package t;
                public class Api {
                    public Api() { }
                    public static void work() { }
                    public String label() { return "a"; }
                    public static String name(Object o) { return "n"; }
                }
                """;
        final String fn = "package t; public interface Fn<T> { void apply(T t); }";
        final String strFn = "package t; public interface StrFn extends Fn<String> { void apply(String s); }";
        final String point = "package t; public record Point(int x, int y) { }";
        assertClean(new Scenario(dir)
                .both(api, fn, strFn, point)
                .consumer("""
                        package c;
                        import java.util.function.*;
                        public class User {
                            record Local(String name, t.Point point) { }
                            Object use(t.Point p, String s) {
                                Runnable a = t.Api::work;
                                Runnable b = () -> t.Api.work();
                                Function<t.Api, String> c = t.Api::label;
                                Function<Object, String> d = t.Api::name;
                                Supplier<t.Api> e = t.Api::new;
                                Runnable f = (Runnable & java.io.Serializable) () -> t.Api.work();
                                t.StrFn g = str -> { };
                                t.Fn<String> h = str -> { };
                                return "p=" + p + s + p.x() + new Local(s, p);
                            }
                        }
                        """)
                .options(b -> b.showPreexisting(true))
                .run());
    }

    @Test
    void unrelatedTargetChangeLeavesLambdasAlone() {
        assertNone(new Scenario(dir)
                .old("package t; public class Api { public static void work() { } }",
                        "package t; public interface Callback { void call(String s); }")
                .newer("package t; public class Api { public static void work() { } public static void more() { } }",
                        "package t; public interface Callback { void call(String s); default void other() { } }")
                .consumer("""
                        package c;
                        public class User {
                            Object use() {
                                Runnable r = t.Api::work;
                                t.Callback cb = s -> t.Api.work();
                                return r.toString() + cb;
                            }
                        }
                        """)
                .findings());
    }
}
