package bytesearch.analysis;

import bytesearch.config.ConfigLoader;
import bytesearch.core.load.ReflectionApi;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.ReflectionLookup;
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

    @Test
    void invalidReflectionApisAreUsageErrors() throws Exception {
        final List<String> entries = List.of(
                "{ \"owner\": \"a/B\", \"name\": \"find\", \"classArg\": 0, \"nameArgs\": [1] }",
                "{ \"owner\": \"a/B\", \"name\": \"find\", \"kind\": \"member\", \"classArg\": 0, \"nameArgs\": [1] }",
                "{ \"owner\": \"a/B\", \"name\": \"find\", \"kind\": \"field\", \"nameArgs\": [1] }",
                "{ \"owner\": \"a/B\", \"name\": \"find\", \"kind\": \"field\", \"classArg\": 0 }",
                "{ \"owner\": \"a/B\", \"name\": \"find\", \"kind\": \"class\", \"classArg\": 0, \"nameArgs\": [1] }",
                "{ \"owner\": \"a/B\", \"name\": \"find\", \"kind\": \"class\", \"declared\": true,"
                        + " \"nameArgs\": [1] }",
                "{ \"owner\": \"a/B\", \"name\": \"find\", \"kind\": \"field\", \"classArg\": 0, \"nameArgs\": [1],"
                        + " \"paramTypesArg\": 2 }");
        for (int i = 0; i < entries.size(); i++) {
            final Path file = config("api" + i + ".json", "{ \"reflectionApis\": [ " + entries.get(i) + " ] }");
            assertThrows(UsageException.class, () -> ConfigLoader.load(List.of(file)), entries.get(i));
        }
        final Path valid = config("valid.json", """
                { "reflectionApis": [
                  { "owner": "a.B", "name": "find", "kind": "method", "declared": true, "classArg": 0,
                    "nameArgs": [1], "paramTypesArg": 2 },
                  { "owner": "a/B", "name": "load", "kind": "class", "nameArgs": [0, 1] } ] }
                """);
        final List<ReflectionApi> apis = ConfigLoader.load(List.of(valid)).reflectionApis();
        assertEquals(new ReflectionApi("a/B", "find", null, ReflectionLookup.DECLARED_METHOD, 0, List.of(1), 2, -1,
                -1), apis.get(0));
        assertEquals(new ReflectionApi("a/B", "load", null, ReflectionLookup.CLASS, -1, List.of(0, 1), -1, -1, -1),
                apis.get(1));
    }
}
