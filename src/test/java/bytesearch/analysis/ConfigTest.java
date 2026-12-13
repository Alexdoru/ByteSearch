package bytesearch.analysis;

import bytesearch.core.load.UsageException;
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

import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A4.10. */
class ConfigTest {

    @TempDir
    Path dir;

    private Scenario scenario() {
        return new Scenario(dir)
                .old("package t; public class Api { public static void gone() { } public static void other() { } }",
                        "package t; public class Base { public void hook(int x) { } }")
                .newer("package t; public class Api { }", "package t; public class Base { public void hook(long x) { } }")
                .consumer("package c; public class User { void use() { t.Api.gone(); t.Api.other(); } }",
                        "package c; public class Sub extends t.Base { public void hook(int x) { } }",
                        "package shaded.lib; public class Copy { void use() { t.Api.gone(); } }");
    }

    private Path config(String name, String json) throws Exception {
        final Path file = dir.resolve(name);
        Files.writeString(file, json);
        return file;
    }

    @Test
    void ignoreRulesSeverityOverridesAndIgnoredPackages() throws Exception {
        final Path ecosystem = config("ecosystem.json", """
                {
                  "ignore": [ { "code": "MISSING_METHOD", "consumerArtifact": "consumer",
                                "target": "t.Api#gone*", "reason": "fix pending, see #123" } ],
                  "severity": { "OVERRIDE_LOST": "INFO" },
                  "ignorePackages": [ "shaded/" ]
                }
                """);
        final Path repository = config("bytesearch.json", """
                { "severity": { "OVERRIDE_LOST": "ERROR" } }
                """);
        final Report report = scenario().options(b -> b.configs(List.of(ecosystem, repository))).run();
        final Finding ignored = single(report.findings(), FindingCode.MISSING_METHOD, "t/Api.gone ()V");
        assertTrue(ignored.ignored());
        assertEquals("fix pending, see #123", ignored.ignoreReason());
        assertFalse(single(report.findings(), FindingCode.MISSING_METHOD, "t/Api.other ()V").ignored());
        assertEquals(Severity.ERROR, single(report.findings(), FindingCode.OVERRIDE_LOST).severity());
        assertTrue(report.findings().stream().noneMatch(f -> f.consumerClass().startsWith("shaded/")));
        assertEquals(1, report.counts().ignored());
        assertEquals(2, report.counts().errors());
    }

    @Test
    void ignoredFindingsDontFailTheRun() throws Exception {
        final Path config = config("bytesearch.json", """
                { "ignore": [ { "target": "t/Api", "reason": "Api is being rewritten" },
                              { "code": "OVERRIDE_LOST" } ] }
                """);
        final Report report = scenario().options(b -> b.configs(List.of(config)).ignorePackages(List.of("shaded")))
                .run();
        assertEquals(0, report.counts().errors() + report.counts().warnings());
        assertEquals(3, report.counts().ignored());
    }

    @Test
    void invalidConfigIsAUsageError() throws Exception {
        final Path unknownCode = config("a.json", "{ \"severity\": { \"NO_SUCH_CODE\": \"INFO\" } }");
        final Path badSeverity = config("b.json", "{ \"severity\": { \"OVERRIDE_LOST\": \"LOUD\" } }");
        final Path badPattern = config("c.json", "{ \"ignore\": [ { \"target\": \"#x\" } ] }");
        final Path notJson = config("d.json", "{ nope");
        for (final Path file : List.of(unknownCode, badSeverity, badPattern, notJson)) {
            assertThrows(UsageException.class, () -> scenario().options(b -> b.configs(List.of(file))).run(),
                    file.toString());
        }
    }
}
