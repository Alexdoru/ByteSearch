package bytesearch.analysis;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static bytesearch.support.Findings.assertClean;
import static bytesearch.support.Findings.assertError;
import static bytesearch.support.Findings.assertNone;
import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A4.4: the target compiled against a newer dependency than the one on the classpath. */
class OutgoingTest {

    private static final String LIB = "package d; public class Lib { public static void a() { } }";
    private static final String NEWER_LIB = "package d; public class Lib { public static void a() { } "
            + "public static void b() { } }";
    private static final String NEWER_EXTRA = "package d; public class Extra { public static void x() { } }";

    @TempDir
    Path dir;

    private Scenario scenario() {
        return new Scenario(dir)
                .dependency(LIB)
                .newDependency(NEWER_LIB, NEWER_EXTRA)
                .old("package t; public class Api { void use() { d.Lib.a(); } }")
                .newer("package t; public class Api { void use() { d.Lib.a(); d.Lib.b(); d.Extra.x(); } }")
                .consumer("package c; public class User { }");
    }

    @Test
    void referencesIntoAnOlderDependencyAreReported() {
        final Scenario scenario = scenario();
        final Finding missingMethod = single(scenario.findings(), FindingCode.OUTGOING_UNRESOLVED, "d/Lib.b ()V");
        assertError(missingMethod, "java.lang.NoSuchMethodError");
        assertEquals("dependency", missingMethod.targetArtifact());
        assertEquals("target", missingMethod.consumerArtifact());
        assertEquals("t/Api", missingMethod.consumerClass());
        assertTrue(missingMethod.message().startsWith("MISSING_METHOD:"), missingMethod.message());
        assertTrue(missingMethod.message().contains("in dependency as found on the classpath"),
                missingMethod.message());
        final Finding missingClass = single(scenario.findings(), FindingCode.OUTGOING_UNRESOLVED, "d/Extra.x ()V");
        assertTrue(missingClass.message().startsWith("MISSING_CLASS:"), missingClass.message());
    }

    @Test
    void referencesThatAlreadyFailedFromTheOldTargetAreNotReported() {
        assertNone(new Scenario(dir)
                .dependency(LIB)
                .newDependency(NEWER_LIB)
                .oldUsesNewDependency()
                .old("package t; public class Api { void use() { d.Lib.b(); } }")
                .newer("package t; public class Api { void use() { d.Lib.b(); } }")
                .consumer("package c; public class User { }")
                .findings());
    }

    @Test
    void noOutgoingSkipsTheCheck() {
        assertNone(scenario().options(b -> b.outgoing(false)).findings());
    }

    @Test
    void referencesIntoTheJdkOrUnknownLibrariesAreNotOutgoing() {
        assertClean(new Scenario(dir)
                .stub("package lib; public class Elsewhere { public static void x() { } }")
                .both("package t; public class Api { void use() { lib.Elsewhere.x(); System.out.println(); } }")
                .consumer("package c; public class User { }")
                .run());
    }
}
