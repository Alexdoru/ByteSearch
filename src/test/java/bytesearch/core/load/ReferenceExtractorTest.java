package bytesearch.core.load;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.RefRole;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.model.Via;
import bytesearch.core.world.World;
import bytesearch.support.Asm;
import bytesearch.support.Fixture;
import bytesearch.support.TestWorlds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ReferenceExtractorTest {

    private static final String METAFACTORY = "java/lang/invoke/LambdaMetafactory";

    @TempDir
    Path dir;

    private List<Reference> refsOf(String className, int release, String... sources) {
        final World world = TestWorlds.of(Set.of(), TestWorlds.jar(dir, "a", release, sources));
        return world.find(className).references();
    }

    private static Reference find(List<Reference> refs, Predicate<Reference> predicate) {
        return refs.stream().filter(predicate).findFirst()
                .orElseGet(() -> fail("No matching reference in:\n" + refs.stream().map(Reference::toString)
                        .reduce("", (a, b) -> a + b + "\n")));
    }

    @Test
    void ordinaryInstructions() {
        final List<Reference> refs = refsOf("p/User", 17, """
                package p;
                public class User extends Thread implements Runnable {
                    static int counter;
                    Object use(Object o) {
                        counter++;
                        try {
                            Object x = new StringBuilder("s");
                            if (o instanceof CharSequence) { return (String) o; }
                            Object[][] multi = new String[2][3];
                            return User.class;
                        } catch (IllegalStateException e) {
                            return null;
                        }
                    }
                }
                """);
        final Reference superclass = find(refs, r -> r.role() == RefRole.SUPERCLASS);
        assertEquals("java/lang/Thread", superclass.owner());
        assertEquals("java/lang/Runnable", find(refs, r -> r.role() == RefRole.INTERFACE).owner());
        final Reference getstatic = find(refs, r -> r.opcode() == Opcodes.GETSTATIC);
        assertEquals(ReferenceKind.FIELD_ACCESS, getstatic.kind());
        assertEquals("counter", getstatic.name());
        assertEquals(5, getstatic.line());
        find(refs, r -> r.kind() == ReferenceKind.TYPE && r.opcode() == Opcodes.NEW
                && r.owner().equals("java/lang/StringBuilder"));
        find(refs, r -> r.kind() == ReferenceKind.METHOD_CALL && r.opcode() == Opcodes.INVOKESPECIAL
                && r.name().equals("<init>") && r.owner().equals("java/lang/StringBuilder"));
        find(refs, r -> r.kind() == ReferenceKind.TYPE && r.opcode() == Opcodes.INSTANCEOF);
        find(refs, r -> r.kind() == ReferenceKind.TYPE && r.opcode() == Opcodes.CHECKCAST);
        find(refs, r -> r.kind() == ReferenceKind.TYPE && r.opcode() == Opcodes.MULTIANEWARRAY
                && r.owner().equals("java/lang/String"));
        find(refs, r -> r.kind() == ReferenceKind.TYPE && r.via() == Via.LDC && r.owner().equals("p/User"));
        find(refs, r -> r.kind() == ReferenceKind.TYPE && r.owner().equals("java/lang/IllegalStateException"));
        final Reference string = find(refs, r -> r.kind() == ReferenceKind.STRING_CONSTANT);
        assertEquals("s", string.owner());
        assertEquals(Via.LDC, string.via());
    }

    @Test
    void lambdaCallSiteIsUnpacked() {
        final List<Reference> refs = refsOf("p/User", 17, """
                package p;
                public class User {
                    java.util.function.Function<String, Integer> use() {
                        return String::length;
                    }
                }
                """);
        final Reference bootstrap = find(refs, r -> r.role() == RefRole.BOOTSTRAP);
        assertEquals(METAFACTORY, bootstrap.owner());
        assertEquals("metafactory", bootstrap.name());
        assertEquals(Via.INVOKEDYNAMIC, bootstrap.via());
        assertEquals(Opcodes.H_INVOKESTATIC, bootstrap.opcode());
        final Reference impl = find(refs, r -> r.kind() == ReferenceKind.METHOD_HANDLE && r.role() == RefRole.BSM_ARG);
        assertEquals("java/lang/String.length ()I", impl.targetDisplay());
        assertEquals(Opcodes.H_INVOKEVIRTUAL, impl.opcode());
        assertTrue(impl.lambdaSite());
        final Reference sam = find(refs, r -> r.role() == RefRole.LAMBDA_SAM);
        assertEquals("java/util/function/Function.apply (Ljava/lang/Object;)Ljava/lang/Object;", sam.targetDisplay());
        assertTrue(sam.itf());
        find(refs, r -> r.role() == RefRole.CALLSITE_TYPE && r.owner().equals("java/util/function/Function"));
        find(refs, r -> r.role() == RefRole.BSM_ARG && r.kind() == ReferenceKind.TYPE
                && r.owner().equals("java/lang/Integer"));
        assertEquals(4, sam.line());
    }

    @Test
    void altMetafactoryMarkersAndBridgesFollowTheSam() {
        final String altDesc = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                + "[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;";
        final int flags = 2 | 4;
        final Path jar = Fixture.writeJar(dir.resolve("a.jar"), Map.of("p/Dyn.class",
                Asm.classWithRun("p/Dyn", Opcodes.V1_8, mv -> {
                    mv.visitInvokeDynamicInsn("apply", "()Lp/StrFn;",
                            new Handle(Opcodes.H_INVOKESTATIC, METAFACTORY, "altMetafactory", altDesc, false),
                            org.objectweb.asm.Type.getMethodType("(Ljava/lang/String;)V"),
                            new Handle(Opcodes.H_INVOKESTATIC, "p/Dyn", "impl", "(Ljava/lang/String;)V", false),
                            org.objectweb.asm.Type.getMethodType("(Ljava/lang/String;)V"),
                            flags, 1, org.objectweb.asm.Type.getObjectType("p/Marker"),
                            1, org.objectweb.asm.Type.getMethodType("(Ljava/lang/Object;)V"));
                    mv.visitInsn(Opcodes.POP);
                })));
        final List<Reference> refs = TestWorlds.of(Set.of(), jar).find("p/Dyn").references();
        int samIndex = -1;
        for (int i = 0; i < refs.size(); i++) {
            if (refs.get(i).role() == RefRole.LAMBDA_SAM) {
                samIndex = i;
            }
        }
        assertEquals("p/StrFn.apply (Ljava/lang/String;)V", refs.get(samIndex).targetDisplay());
        final Reference marker = refs.get(samIndex + 1);
        assertEquals(RefRole.LAMBDA_MARKER, marker.role());
        assertEquals("p/Marker", marker.owner());
        final Reference bridge = refs.get(samIndex + 2);
        assertEquals(RefRole.LAMBDA_BRIDGE, bridge.role());
        assertEquals("p/StrFn.apply (Ljava/lang/Object;)V", bridge.targetDisplay());
    }

    @Test
    void serializableIntersectionLambdaRecordsItsMarker() {
        final List<Reference> refs = refsOf("p/User", 17,
                "package p; public interface Marker { }",
                "package p; public class User { Object use() { return (Runnable & Marker & java.io.Serializable) () -> { }; } }");
        find(refs, r -> r.role() == RefRole.LAMBDA_MARKER && r.owner().equals("p/Marker"));
    }

    @Test
    void stringConcatAndRecordBootstraps() {
        final List<Reference> refs = refsOf("p/Point", 17, """
                package p;
                public record Point(int x, String label) {
                    String show() { return "x=" + x + label; }
                }
                """);
        find(refs, r -> r.role() == RefRole.BOOTSTRAP && r.owner().equals("java/lang/invoke/StringConcatFactory"));
        find(refs, r -> r.kind() == ReferenceKind.STRING_CONSTANT && r.via() == Via.INVOKEDYNAMIC
                && r.owner().contains("x="));
        find(refs, r -> r.role() == RefRole.BOOTSTRAP && r.owner().equals("java/lang/runtime/ObjectMethods"));
        final Reference getter = find(refs, r -> r.kind() == ReferenceKind.METHOD_HANDLE
                && r.opcode() == Opcodes.H_GETFIELD);
        assertEquals("p/Point", getter.owner());
    }

    @Test
    void nestedConstantDynamicIsUnpackedRecursively() {
        final String bsm = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;";
        final String wrap = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;"
                + "Ljava/lang/Object;)Ljava/lang/Object;";
        final ConstantDynamic inner = new ConstantDynamic("inner", "Lq/Value;",
                new Handle(Opcodes.H_INVOKESTATIC, "q/Consts", "make", bsm, false), "name");
        final ConstantDynamic outer = new ConstantDynamic("outer", "Ljava/lang/Object;",
                new Handle(Opcodes.H_INVOKESTATIC, "q/Consts", "wrap", wrap, false), inner);
        final Path jar = Fixture.writeJar(dir.resolve("a.jar"), Map.of("p/Dyn.class",
                Asm.classWithRun("p/Dyn", Opcodes.V11, mv -> {
                    mv.visitLdcInsn(outer);
                    mv.visitInsn(Opcodes.POP);
                })));
        final World world = TestWorlds.of(Set.of(), jar);
        final ClassInfo dyn = world.find("p/Dyn");
        final List<Reference> refs = dyn.references();
        find(refs, r -> r.role() == RefRole.BOOTSTRAP && r.name().equals("wrap") && r.via() == Via.CONSTANT_DYNAMIC);
        final Reference make = find(refs, r -> r.role() == RefRole.BOOTSTRAP && r.name().equals("make"));
        assertEquals(Via.CONSTANT_DYNAMIC, make.via());
        assertEquals(Asm.FIRST_LINE, make.line());
        find(refs, r -> r.kind() == ReferenceKind.TYPE && r.owner().equals("q/Value"));
        find(refs, r -> r.kind() == ReferenceKind.STRING_CONSTANT && r.owner().equals("name"));
    }
}
