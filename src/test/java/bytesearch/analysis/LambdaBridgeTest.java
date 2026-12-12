package bytesearch.analysis;

import bytesearch.report.FindingCode;
import bytesearch.support.Asm;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.nio.file.Path;

import static bytesearch.support.Findings.assertClean;
import static bytesearch.support.Findings.single;

/**
 * An altMetafactory call site whose bridges cover an abstract method of a superinterface. javac puts such bridges
 * in the interface as default methods, so the interface and call site are generated with ASM.
 */
class LambdaBridgeTest {

    private static final String ALT_DESC = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
            + "Ljava/lang/invoke/MethodType;[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;";
    private static final String FN = "package t; public interface Fn<T> { void apply(T t); }";

    @TempDir
    Path dir;

    private static byte[] strFnWithoutBridge() {
        final ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT, "t/StrFn", null,
                "java/lang/Object", new String[] {"t/Fn"});
        cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "apply", "(Ljava/lang/String;)V", null, null)
                .visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] consumer(boolean withBridge) {
        return Asm.classWithRun("c/Dyn", Opcodes.V1_8, mv -> {
            final Handle alt = new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory",
                    "altMetafactory", ALT_DESC, false);
            final Handle impl = new Handle(Opcodes.H_INVOKESTATIC, "c/Dyn", "run", "()V", false);
            final Type sam = Type.getMethodType("(Ljava/lang/String;)V");
            if (withBridge) {
                mv.visitInvokeDynamicInsn("apply", "()Lt/StrFn;", alt, sam, impl, sam, 4, 1,
                        Type.getMethodType("(Ljava/lang/Object;)V"));
            } else {
                mv.visitInvokeDynamicInsn("apply", "()Lt/StrFn;", alt, sam, impl, sam, 0);
            }
            mv.visitInsn(Opcodes.POP);
        });
    }

    @Test
    void bridgesCoverSuperinterfaceMethods() {
        assertClean(new Scenario(dir)
                .both(FN)
                .oldClass("t/StrFn", strFnWithoutBridge())
                .newClass("t/StrFn", strFnWithoutBridge())
                .consumerClass("c/Dyn", consumer(true))
                .options(b -> b.showPreexisting(true))
                .run());
    }

    @Test
    void missingBridgeIsReportedWhenTheInterfaceLosesItsDefault() {
        final String strFnWithDefault = """
                package t;
                public interface StrFn extends Fn<String> { void apply(String s); }
                """;
        single(new Scenario(dir)
                .old(FN, strFnWithDefault)
                .newer(FN)
                .newClass("t/StrFn", strFnWithoutBridge())
                .consumerClass("c/Dyn", consumer(false))
                .findings(), FindingCode.LAMBDA_INTERFACE_MISMATCH);
    }
}
