package bytesearch.core.load;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.model.ReflectionFact;
import bytesearch.core.model.ReflectionLookup;
import bytesearch.support.Fixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A4.6: reflection facts. */
class ReflectionExtractorTest {

    private static final String CLASS = "java/lang/Class.";
    private static final String LOOKUP = "java/lang/invoke/MethodHandles$Lookup.";

    @TempDir
    Path dir;

    private List<Reference> facts(String source) {
        final Artifact artifact = new ArtifactLoader(new Diagnostics()).load(Fixture.writeJar(dir.resolve("r.jar"),
                Fixture.compile(dir, 17, List.of(), List.of(source))));
        return artifact.classes().stream()
                .flatMap(info -> info.references().stream())
                .filter(ref -> ref.kind() == ReferenceKind.REFLECTION)
                .toList();
    }

    private static ReflectionFact fact(ReflectionLookup lookup, List<String> names, String api, String memberDesc) {
        return new ReflectionFact(lookup, List.of("p/R"), names, api, memberDesc);
    }

    @Test
    void constantLookupsOfTheJdkApis() {
        final List<Reference> refs = facts("""
                package p;
                import java.lang.invoke.*;
                public class R {
                    int x;
                    R(String s) { }
                    void m() { }
                    void m(int a, String b) { }
                    void run() throws Throwable {
                        R.class.getDeclaredField("x");
                        R.class.getMethod("m", int.class, String.class);
                        R.class.getMethod("m");
                        Class.forName("p.R").getField("x");
                        MethodHandles.lookup().findVirtual(R.class, "m",
                                MethodType.methodType(void.class, int.class, String.class));
                        MethodHandles.lookup().findGetter(R.class, "x", int.class);
                        MethodHandles.lookup().findConstructor(R.class,
                                MethodType.methodType(void.class, String.class));
                        R.class.getDeclaredConstructor(String.class);
                    }
                }
                """);
        assertEquals(List.of(
                fact(ReflectionLookup.DECLARED_FIELD, List.of("x"), CLASS + "getDeclaredField", null),
                fact(ReflectionLookup.METHOD, List.of("m"), CLASS + "getMethod", "(ILjava/lang/String;)"),
                fact(ReflectionLookup.METHOD, List.of("m"), CLASS + "getMethod", "()"),
                fact(ReflectionLookup.CLASS, List.of(), CLASS + "forName", null),
                fact(ReflectionLookup.FIELD, List.of("x"), CLASS + "getField", null),
                fact(ReflectionLookup.METHOD, List.of("m"), LOOKUP + "findVirtual", "(ILjava/lang/String;)V"),
                fact(ReflectionLookup.FIELD, List.of("x"), LOOKUP + "findGetter", "I"),
                fact(ReflectionLookup.CONSTRUCTOR, List.of(), LOOKUP + "findConstructor", "(Ljava/lang/String;)V"),
                fact(ReflectionLookup.CONSTRUCTOR, List.of(), CLASS + "getDeclaredConstructor",
                        "(Ljava/lang/String;)V")),
                refs.stream().map(ReflectionFact::of).toList());
        assertTrue(refs.stream().allMatch(ref -> ref.line() > 0), refs.toString());
    }

    @Test
    void valuesThatArentConstantGiveNoFact() {
        assertEquals(List.of(), facts("""
                package p;
                public class R {
                    void run(String name, boolean flag) throws Exception {
                        R.class.getDeclaredField(name);
                        R.class.getDeclaredField(flag ? "a" : "b");
                        String other = "c";
                        if (flag) {
                            other = "d";
                        }
                        R.class.getDeclaredField(other);
                        getClass().getDeclaredField("e");
                    }
                }
                """));
    }

    @Test
    void parameterTypesThatArentConstantLeaveTheDescriptorOut() {
        final List<Reference> refs = facts("""
                package p;
                public class R {
                    void run(Class<?> type) throws Exception {
                        R.class.getMethod("m", type);
                        R.class.getConstructor(type);
                    }
                }
                """);
        assertEquals(List.of(fact(ReflectionLookup.METHOD, List.of("m"), CLASS + "getMethod", null)),
                refs.stream().map(ReflectionFact::of).toList());
    }
}
