package bytesearch.analysis;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Report;
import bytesearch.report.Severity;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static bytesearch.support.Findings.assertClean;
import static bytesearch.support.Findings.assertError;
import static bytesearch.support.Findings.assertNone;
import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A4.6. */
class ReflectionTest {

    private static final String BASE = "package t; public class Base { }";
    private static final String MACHINE = """
            package t;
            public class Machine extends Base {
                private int energy;
                public String label;
                protected int shared;
                public Machine() { }
                public Machine(String name) { }
                public void tick() { }
                public void tick(int times) { }
                public void inherited() { }
            }
            """;
    private static final String GONE = "package t; public class Gone { }";

    /** NEW: energy, tick(int) and Machine(String) removed; shared and inherited() moved up into Base. */
    private static final String NEW_BASE = """
            package t;
            public class Base {
                protected int shared;
                public void inherited() { }
            }
            """;
    private static final String NEW_MACHINE = """
            package t;
            public class Machine extends Base {
                public String label;
                public Machine() { }
                public void tick() { }
            }
            """;

    /** A helper shaped like common reflection helper libraries; its calls are described in {@link #HELPER_CONFIG}. */
    private static final String HELPER = """
            package lib;
            public class Reflect {
                public static java.lang.reflect.Field findField(Class<?> c, String... names) { return null; }
                public static Object getValue(Class<?> c, Object o, String... names) { return null; }
                public static Object getValue(Class<?> c, Object o, int index) { return null; }
                public static java.lang.reflect.Method findMethod(Class<?> c, Object o, String[] names,
                                                                  Class<?>... types) { return null; }
                public static Class<?> getClass(ClassLoader loader, String... names) { return null; }
            }
            """;
    private static final String HELPER_CONFIG = """
            { "reflectionApis": [
              { "owner": "lib.Reflect", "name": "findField", "kind": "field", "declared": true,
                "classArg": 0, "nameArgs": [1] },
              { "owner": "lib/Reflect", "name": "getValue", "kind": "field", "classArg": 0, "nameArgs": [2],
                "desc": "(Ljava/lang/Class;Ljava/lang/Object;[Ljava/lang/String;)Ljava/lang/Object;" },
              { "owner": "lib/Reflect", "name": "findMethod", "kind": "method", "declared": true,
                "classArg": 0, "nameArgs": [2], "paramTypesArg": 3 },
              { "owner": "lib/Reflect", "name": "getClass", "kind": "class", "nameArgs": [1] }
            ] }
            """;

    @TempDir
    Path dir;

    private Scenario scenario(String... consumer) {
        return new Scenario(dir)
                .dependency(HELPER)
                .old(BASE, MACHINE, GONE)
                .newer(NEW_BASE, NEW_MACHINE)
                .consumer(consumer)
                .options(b -> b.reflection(true));
    }

    @Test
    void removedFieldsMethodsAndConstructorsAreErrors() {
        final List<Finding> findings = scenario("""
                package c;
                public class User {
                    void use() throws Exception {
                        t.Machine.class.getDeclaredField("energy");
                        t.Machine.class.getMethod("tick", int.class);
                        t.Machine.class.getMethod("tick");
                        t.Machine.class.getConstructor(String.class);
                        t.Machine.class.getConstructor();
                        t.Machine.class.getField("label");
                    }
                }
                """).findings();
        assertEquals(3, findings.size(), findings.toString());
        final Finding field = single(findings, FindingCode.REFLECTION_FIELD_MISSING, "t/Machine.energy");
        assertError(field, "java.lang.NoSuchFieldException");
        assertEquals("Class.getDeclaredField looks up field t/Machine.energy, which no longer exists",
                field.message());
        assertEquals("use()V", field.consumerMethod());
        assertTrue(field.lines().get(0) > 0);
        assertError(single(findings, FindingCode.REFLECTION_METHOD_MISSING, "t/Machine.tick (I)"),
                "java.lang.NoSuchMethodException");
        assertError(single(findings, FindingCode.REFLECTION_METHOD_MISSING,
                "t/Machine.<init> (Ljava/lang/String;)V"), "java.lang.NoSuchMethodException");
    }

    @Test
    void methodHandleLookups() {
        final List<Finding> findings = scenario("""
                package c;
                import java.lang.invoke.*;
                public class User {
                    void use() throws Exception {
                        MethodHandles.Lookup lookup = MethodHandles.lookup();
                        lookup.findVirtual(t.Machine.class, "tick", MethodType.methodType(void.class, int.class));
                        lookup.findVirtual(t.Machine.class, "tick", MethodType.methodType(void.class));
                        lookup.findGetter(t.Machine.class, "energy", int.class);
                        lookup.findGetter(t.Machine.class, "label", String.class);
                        lookup.findConstructor(t.Machine.class, MethodType.methodType(void.class, String.class));
                    }
                }
                """).findings();
        assertEquals(3, findings.size(), findings.toString());
        single(findings, FindingCode.REFLECTION_METHOD_MISSING, "t/Machine.tick (I)V");
        single(findings, FindingCode.REFLECTION_FIELD_MISSING, "t/Machine.energy I");
        single(findings, FindingCode.REFLECTION_METHOD_MISSING, "t/Machine.<init> (Ljava/lang/String;)V");
    }

    @Test
    void withoutParameterTypesAnyOverloadWillDo() {
        assertClean(scenario("""
                package c;
                public class User {
                    void use(Class<?>[] types) throws Exception {
                        t.Machine.class.getMethod("tick", types);
                    }
                }
                """).run());
    }

    @Test
    void membersMovedToASuperclassAreOnlyMissingForDeclaredLookups() {
        final List<Finding> findings = scenario("""
                package c;
                public class User {
                    void use() throws Exception {
                        t.Machine.class.getMethod("inherited");
                        t.Machine.class.getDeclaredMethod("inherited");
                    }
                }
                """).findings();
        assertEquals(1, findings.size(), findings.toString());
        assertEquals("Class.getDeclaredMethod looks up method t/Machine.inherited (), which no longer exists",
                single(findings, FindingCode.REFLECTION_METHOD_MISSING).message());
    }

    @Test
    void onlyClassNamesPassedToAClassLookupAreChecked() {
        final List<Finding> findings = scenario("""
                package c;
                public class User {
                    String name() { return "t.Gone"; }
                    Class<?> load() throws Exception { return Class.forName("t.Gone"); }
                    Class<?> kept() throws Exception { return Class.forName("t.Machine"); }
                }
                """).findings();
        final Finding lookup = single(findings, FindingCode.REFLECTION_CLASS_MISSING, "t/Gone");
        assertEquals("load()Ljava/lang/Class;", lookup.consumerMethod());
        assertEquals("Class.forName looks up class t/Gone, which was removed", lookup.message());
        assertError(lookup, "java.lang.ClassNotFoundException");
        assertEquals(1, findings.size(), findings.toString());
    }

    @Test
    void customReflectionApis() throws Exception {
        final Path config = dir.resolve("bytesearch.json");
        Files.writeString(config, HELPER_CONFIG);
        final List<Finding> findings = scenario("""
                package c;
                import lib.Reflect;
                public class User {
                    void use() {
                        Reflect.findField(t.Machine.class, "field_1_a", "energy");
                        Reflect.findField(t.Machine.class, "field_2_b", "label");
                        Reflect.findField(t.Machine.class, "shared");
                        Reflect.getValue(t.Machine.class, null, "shared");
                        Reflect.getValue(t.Machine.class, null, "field_3_c");
                        Reflect.getValue(t.Machine.class, null, 0);
                        Reflect.findMethod(t.Machine.class, null, new String[] {"func_1_a", "tick"}, int.class);
                        Reflect.findMethod(t.Machine.class, null, new String[] {"func_2_b", "tick"});
                        Reflect.getClass(null, "t.Gone", "t.Other");
                        Reflect.getClass(null, "t.Gone", "t.Machine");
                    }
                }
                """).options(b -> b.reflection(true).configs(List.of(config))).findings();
        assertEquals(4, findings.size(), findings.toString());
        final Finding field = single(findings, FindingCode.REFLECTION_FIELD_MISSING, "t/Machine.field_1_a / energy");
        assertEquals(Severity.ERROR, field.severity());
        assertEquals(null, field.expectedRuntimeError());
        assertEquals("Reflect.findField looks up field t/Machine.field_1_a / energy, which no longer exists",
                field.message());
        single(findings, FindingCode.REFLECTION_FIELD_MISSING, "t/Machine.shared");
        single(findings, FindingCode.REFLECTION_METHOD_MISSING, "t/Machine.func_1_a / tick (I)");
        assertEquals("Reflect.getClass looks up classes t/Gone / t/Other, which no longer exist",
                single(findings, FindingCode.REFLECTION_CLASS_MISSING, "t/Gone / t/Other").message());
    }

    @Test
    void preexistingLookupsAreOnlyCounted() {
        final Report report = scenario("""
                package c;
                public class User {
                    void use() throws Exception {
                        t.Machine.class.getDeclaredField("neverThere");
                    }
                }
                """).run();
        assertNone(report.findings());
        assertEquals(1, report.counts().preexisting());
    }

    @Test
    void unchangedLookupsAreClean() {
        assertClean(new Scenario(dir)
                .both(BASE, MACHINE)
                .consumer("""
                        package c;
                        import java.lang.invoke.*;
                        public class User {
                            void use() throws Throwable {
                                t.Machine.class.getDeclaredField("energy");
                                t.Machine.class.getMethod("tick", int.class);
                                t.Machine.class.getConstructor(String.class);
                                MethodHandles.lookup().findVirtual(t.Machine.class, "tick",
                                        MethodType.methodType(void.class, int.class));
                                Class.forName("t.Machine");
                            }
                        }
                        """)
                .options(b -> b.reflection(true))
                .run());
    }

    @Test
    void nothingWithoutTheReflectionOption() {
        assertNone(scenario("""
                package c;
                public class User {
                    void use() throws Exception {
                        t.Machine.class.getDeclaredField("energy");
                        Class.forName("t.Gone");
                    }
                }
                """).options(b -> b.reflection(false)).findings());
    }

    /** --all: a classpath of the consumer and the NEW target. */
    private Report runAll(Scenario scenario, boolean showUnknown) throws Exception {
        final Path classpath = dir.resolve("all");
        Files.createDirectories(classpath);
        Files.copy(scenario.classpathDir().resolve("consumer.jar"), classpath.resolve("consumer.jar"));
        Files.copy(scenario.newJar(), classpath.resolve("target.jar"));
        return scenario.run(LinkageOptions.builder()
                .all(true)
                .classpath(List.of(classpath.toString()))
                .showUnknown(showUnknown)
                .reflection(true)
                .build());
    }

    @Test
    void wholeClasspathReportsLookupsOfMissingClassesAndMembers() throws Exception {
        final Scenario scenario = scenario("""
                package c;
                public class User {
                    void use() throws Exception {
                        t.Machine.class.getDeclaredField("energy");
                        t.Machine.class.getDeclaredField("label");
                        Class.forName("t.Gone");
                        Class.forName("elsewhere.Unknown");
                        Object[] strings = { "t.Missing", "t.Machine" };
                    }
                }
                """);
        final Report report = runAll(scenario, true);
        final List<Finding> findings = report.findings().stream()
                .filter(f -> f.code() != FindingCode.MISSING_CLASS).toList();
        assertEquals(Severity.ERROR,
                single(findings, FindingCode.REFLECTION_FIELD_MISSING, "t/Machine.energy").severity());
        assertEquals("Class.forName looks up class t/Gone, which isn't on the classpath",
                single(findings, FindingCode.REFLECTION_CLASS_MISSING, "t/Gone").message());
        single(findings, FindingCode.PLATFORM_UNKNOWN, "elsewhere/Unknown");
        assertEquals(3, findings.size(), findings.toString());
        assertEquals(1, report.counts().unknown());
    }
}
