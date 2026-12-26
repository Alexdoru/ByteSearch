package bytesearch.core.resolve;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.resolve.Resolution.Failed;
import bytesearch.core.resolve.Resolution.FailureKind;
import bytesearch.core.resolve.Resolution.Resolved;
import bytesearch.core.resolve.Resolution.Unknown;
import bytesearch.core.world.World;
import bytesearch.report.FindingCode;
import bytesearch.support.Asm;
import bytesearch.support.Fixture;
import bytesearch.support.TestWorlds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResolverTest {

    @TempDir
    Path dir;

    private Resolver resolver(Set<String> targetNames, Path... jars) {
        return new Resolver(TestWorlds.of(targetNames, jars));
    }

    private static String declaring(Resolution resolution) {
        return assertInstanceOf(Resolved.class, resolution).declaringClass().getName();
    }

    @Test
    void fieldResolutionSearchesInterfacesBeforeSuperclass() {
        final Resolver resolver = resolver(Set.of(), TestWorlds.jar(dir, "a", 17,
                "package p; public interface I { int X = 1; }",
                "package p; public class S { public static int X = 2; }",
                "package p; public class C extends S implements I { }"));
        assertEquals("p/I", declaring(resolver.resolveField("p/C", "X", "I", trace())));
    }

    @Test
    void methodResolutionPicksMaximallySpecificDefault() {
        final Resolver resolver = resolver(Set.of(), TestWorlds.jar(dir, "a", 17,
                "package p; public interface A { default void m() { } }",
                "package p; public interface B extends A { default void m() { } }",
                "package p; public class C implements A, B { }"));
        assertEquals("p/B", declaring(resolver.resolveMethod("p/C", "m", "()V", trace())));
    }

    @Test
    void interfaceMethodResolutionFallsBackToObject() {
        final Resolver resolver = resolver(Set.of(), TestWorlds.jar(dir, "a", 17, "package p; public interface I { }"));
        assertEquals("java/lang/Object", declaring(resolver.resolveInterfaceMethod("p/I", "hashCode", "()I", trace())));
    }

    @Test
    void signaturePolymorphicMethodsAlwaysResolve() {
        final Resolver resolver = resolver(Set.of(), TestWorlds.jar(dir, "a", 17, "package p; public class X { }"));
        assertEquals("java/lang/invoke/MethodHandle", declaring(resolver.resolveMethod(
                "java/lang/invoke/MethodHandle", "invokeExact", "(Ljava/lang/String;I)J", trace())));
        assertEquals("java/lang/invoke/VarHandle", declaring(resolver.resolveMethod(
                "java/lang/invoke/VarHandle", "compareAndSet", "(Lp/X;II)Z", trace())));
    }

    @Test
    void arrayTypes() {
        final Resolver resolver = resolver(Set.of(), TestWorlds.jar(dir, "a", 17, "package p; public class C { }"));
        assertEquals("p/C", declaring(resolver.resolveClass("[[Lp/C;", trace())));
        assertNull(assertInstanceOf(Resolved.class, resolver.resolveClass("[I", trace())).declaringClass());
        assertEquals("java/lang/Object", declaring(resolver.resolveMethod("[I", "clone", "()Ljava/lang/Object;", trace())));
        assertInstanceOf(Unknown.class, resolver.resolveClass("[Lp/Missing;", trace()));
    }

    @Test
    void missingSupertypeIsUnknownOnlyWhenTheLookupReachesIt() {
        final Path stub = TestWorlds.jar(dir.resolve("stub"), "stub", 17, "package lib; public class Gone { }");
        final Path jar = Fixture.writeJar(dir.resolve("a.jar"), Fixture.compile(dir, 17, List.of(stub), List.of(
                "package p; public class C extends lib.Gone { public void own() { } }")));
        final Resolver resolver = resolver(Set.of(), jar);
        assertEquals("p/C", declaring(resolver.resolveMethod("p/C", "own", "()V", trace())));
        assertEquals("lib/Gone", assertInstanceOf(Unknown.class,
                resolver.resolveMethod("p/C", "inherited", "()V", trace())).missingClass());
    }

    @Test
    void missingClassIsFailedWhenTheTargetDefinesItsName() {
        final Resolver resolver = resolver(Set.of("t/Gone"), TestWorlds.jar(dir, "a", 17, "package p; public class C { }"));
        final Failed failed = assertInstanceOf(Failed.class, resolver.resolveClass("t/Gone", trace()));
        assertEquals(FailureKind.MISSING_CLASS, failed.kind());
        assertInstanceOf(Unknown.class, resolver.resolveClass("t/Other", trace()));
    }

    @Test
    void constructorsAreNotInherited() {
        final Resolver resolver = resolver(Set.of(), TestWorlds.jar(dir, "a", 17,
                "package p; public class C { public C(String s) { } }"));
        final Failed failed = assertInstanceOf(Failed.class, resolver.resolveMethod("p/C", "<init>", "()V", trace()));
        assertEquals(FailureKind.MISSING_METHOD, failed.kind());
    }

    @Test
    void resultsAreMemoized() {
        final Resolver resolver = resolver(Set.of(), TestWorlds.jar(dir, "a", 17, "package p; public class C { }"));
        assertSame(resolver.resolveMethod("p/C", "toString", "()Ljava/lang/String;", trace()),
                resolver.resolveMethod("p/C", "toString", "()Ljava/lang/String;", trace()));
    }

    @Test
    void traceRecordsLookupsOfTargetClassesEvenWhenMemoized() {
        final World world = TestWorlds.of(Set.of("p/Base"), TestWorlds.jar(dir, "a", 17,
                "package p; public class Base { public void m() { } }", "package p; public class C extends Base { }"));
        final Resolver resolver = new Resolver(world);
        final bytesearch.core.world.Trace first = world.newTrace();
        resolver.resolveMethod("p/C", "m", "()V", first);
        final bytesearch.core.world.Trace second = world.newTrace();
        resolver.resolveMethod("p/C", "m", "()V", second);
        assertTrue(first.touched());
        assertTrue(second.touched());
    }

    @Test
    void nestmatesMayAccessPrivateMembersFromJava11() {
        final World world = TestWorlds.of(Set.of(), TestWorlds.jar(dir, "a", 11, """
                package p;
                public class Outer {
                    private int secret;
                    class Inner { int get(Outer o) { return o.secret; } }
                }
                """));
        final ClassInfo inner = world.find("p/Outer$Inner");
        final Reference getSecret = inner.references().stream()
                .filter(r -> r.kind() == ReferenceKind.FIELD_ACCESS && "secret".equals(r.name()))
                .findFirst().orElseThrow();
        assertTrue(new ReferenceEvaluator(world).evaluate(getSecret, List.of(), inner, world.newTrace()).ok());
    }

    @Test
    void privateAccessBetweenPreJava11ClassesIsIllegal() {
        final ClassWriter owner = new ClassWriter(0);
        owner.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "p/Outer", null, "java/lang/Object", null);
        owner.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "secret", "I", null, null).visitEnd();
        owner.visitEnd();
        final byte[] accessor = Asm.classWithRun("p/Outer$Inner", Opcodes.V1_8, mv -> {
            mv.visitFieldInsn(Opcodes.GETSTATIC, "p/Outer", "secret", "I");
            mv.visitInsn(Opcodes.POP);
        });
        final Path jar = Fixture.writeJar(dir.resolve("a.jar"), Map.of(
                "p/Outer.class", owner.toByteArray(), "p/Outer$Inner.class", accessor));
        final World world = TestWorlds.of(Set.of(), jar);
        final ClassInfo inner = world.find("p/Outer$Inner");
        final Reference ref = inner.references().stream()
                .filter(r -> r.kind() == ReferenceKind.FIELD_ACCESS).findFirst().orElseThrow();
        final Outcome outcome = new ReferenceEvaluator(world).evaluate(ref, List.of(), inner, world.newTrace());
        assertEquals(FindingCode.ILLEGAL_ACCESS, outcome.code());
    }

    private bytesearch.core.world.Trace trace() {
        return new bytesearch.core.world.Trace(Set.of());
    }
}
