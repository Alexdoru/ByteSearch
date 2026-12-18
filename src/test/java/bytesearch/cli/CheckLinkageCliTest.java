package bytesearch.cli;

import bytesearch.support.Scenario;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckLinkageCliTest {

    private static final Path GOLDEN = Path.of("src/test/resources/golden/check-linkage.json");
    private static final Path MARKDOWN_GOLDEN = Path.of("src/test/resources/golden/check-linkage.md");
    private static final Path TEXT_GOLDEN = Path.of("src/test/resources/golden/check-linkage.txt");

    @TempDir
    Path dir;

    private record Result(int exitCode, String out, String err) {
    }

    private static Result cli(String... args) {
        final StringWriter out = new StringWriter();
        final StringWriter err = new StringWriter();
        final int exitCode = Main.run(args, new PrintWriter(out, true), new PrintWriter(err, true));
        return new Result(exitCode, out.toString(), err.toString());
    }

    private Scenario brokenScenario() {
        return new Scenario(dir)
                .old("package t; public class Api { public static void gone() { } public static void kept() { } }",
                        "package t; public class Base { public void inherited() { } }")
                .newer("package t; public class Api { public static void kept() { } }",
                        "package t; public class Base { }")
                .consumer("""
                        package c;
                        public class User extends t.Base {
                            Runnable use() {
                                t.Api.gone();
                                t.Api.kept();
                                inherited();
                                return t.Api::gone;
                            }
                        }
                        """);
    }

    private static List<String> baseArgs(Scenario scenario, String... extra) {
        final List<String> args = new ArrayList<>(List.of("check-linkage",
                "--classpath", scenario.classpathDir().toString(), "--new", scenario.newJar().toString()));
        args.addAll(List.of(extra));
        return args;
    }

    @Test
    void textReportAndExitCodeOne() {
        final Scenario scenario = brokenScenario();
        final Result result = cli(baseArgs(scenario).toArray(String[]::new));
        assertEquals(1, result.exitCode(), result.err());
        assertTrue(result.out().startsWith("ByteSearch check-linkage: FAILED - 2 errors"), result.out());
        assertTrue(result.out().contains("By code: MISSING_METHOD 2"), result.out());
        final String nl = System.lineSeparator();
        assertTrue(result.out().contains("== consumer ==" + nl + nl + "  ERROR"), result.out());
        assertTrue(result.out().contains("not found" + nl + nl + "  ERROR"), "blank line between entries");
        assertTrue(result.out().contains("ERROR MISSING_METHOD  t/Api.gone ()V in target"), result.out());
        assertTrue(result.out().contains("      c/User.use()Ljava/lang/Runnable; lines 4, 7 (User.java)"), result.out());
        assertTrue(result.out().contains("no platform classes given"), result.out());
    }

    @Test
    void failOnNeverExitsZero() {
        final Result result = cli(baseArgs(brokenScenario(), "--fail-on", "never").toArray(String[]::new));
        assertEquals(0, result.exitCode(), result.err());
    }

    @Test
    void failOnWarningFailsOnWarningsOnly() {
        final Scenario scenario = new Scenario(dir)
                .platform("package p; public class PBase { }")
                .old("package t; public class Api extends p.PBase { public void extra() { } }")
                .newer("package t; public class Api extends p.PBase { }")
                .consumer("package c; public class User { void use(t.Api api) { api.extra(); } }");
        assertEquals(0, cli(baseArgs(scenario).toArray(String[]::new)).exitCode());
        assertEquals(1, cli(baseArgs(scenario, "--fail-on", "warning").toArray(String[]::new)).exitCode());
        assertEquals(1, cli(baseArgs(scenario, "--platform", scenario.platformJar().toString())
                .toArray(String[]::new)).exitCode());
    }

    @Test
    void cleanRunExitsZero() {
        final Scenario scenario = new Scenario(dir)
                .both("package t; public class Api { public static void kept() { } }")
                .consumer("package c; public class User { void use() { t.Api.kept(); } }");
        final Result result = cli(baseArgs(scenario).toArray(String[]::new));
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains(": OK - 0 errors, 0 warnings, 0 pre-existing"), result.out());
    }

    @Test
    void usageErrorsExitTwo() {
        assertEquals(2, cli("check-linkage", "--classpath", dir.toString()).exitCode());
        final Result missing = cli("check-linkage", "--classpath", dir.resolve("nope").toString(),
                "--new", dir.resolve("new.jar").toString());
        assertEquals(2, missing.exitCode());
        assertTrue(missing.err().contains("No such file or directory"), missing.err());
        assertEquals(2, cli("check-linkage", "--classpath", dir.toString(), "--new", dir.toString(),
                "--format", "markdown").exitCode());
        assertEquals(2, cli("no-such-command").exitCode());
    }

    @Test
    void severalFormatsToFiles() throws Exception {
        final Scenario scenario = brokenScenario();
        final Path text = dir.resolve("out/report.txt");
        final Path json = dir.resolve("out/report.json");
        final Result result = cli(baseArgs(scenario, "--format", "text", "--output", text.toString(),
                "--format", "json", "--output", json.toString()).toArray(String[]::new));
        assertEquals(1, result.exitCode(), result.err());
        assertTrue(result.out().contains("Parsed jars:") && !result.out().contains("MISSING_METHOD"), result.out());
        assertTrue(Files.readString(text).contains("MISSING_METHOD"));
        final JsonObject report = JsonParser.parseString(Files.readString(json)).getAsJsonObject();
        assertEquals(2, report.getAsJsonObject("counts").get("errors").getAsInt());
    }

    @Test
    void allModeAndItsUsageRules() {
        final Scenario scenario = brokenScenario();
        final Result result = cli("check-linkage", "--all", "--classpath", scenario.classpathDir().toString(),
                "--show-unknown", "--mixins", "--format", "markdown");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("no linkage problems found"), result.out());
        assertEquals(2, cli("check-linkage", "--all", "--classpath", scenario.classpathDir().toString(),
                "--new", scenario.newJar().toString()).exitCode());
    }

    @Test
    void jsonReportMatchesGoldenFile() throws Exception {
        final Scenario scenario = brokenScenario();
        final Result result = cli(baseArgs(scenario, "--format", "json").toArray(String[]::new));
        assertEquals(1, result.exitCode(), result.err());
        assertGolden(GOLDEN, normalize(result.out()));
    }

    @Test
    void markdownReportMatchesGoldenFile() throws Exception {
        final Result result = cli(reportArgs("markdown").toArray(String[]::new));
        assertEquals(1, result.exitCode(), result.err());
        assertGolden(MARKDOWN_GOLDEN, result.out().replace("\r\n", "\n"));
    }

    @Test
    void textReportMatchesGoldenFile() throws Exception {
        final Result result = cli(reportArgs("text").toArray(String[]::new));
        assertEquals(1, result.exitCode(), result.err());
        assertGolden(TEXT_GOLDEN, result.out().replace("\r\n", "\n"));
    }

    private List<String> reportArgs(String format) throws Exception {
        final Scenario scenario = new Scenario(dir)
                .old("package t; public class Api { public static void gone() { } public static void other() { } }",
                        "package t; public class Base { public void hook(int x) { } }")
                .newer("package t; public class Api { }", "package t; public class Base { public void hook(long x) { } }")
                .consumer("""
                        package c;
                        public class User {
                            void use() {
                                t.Api.gone();
                                t.Api.other();
                            }
                        }
                        """,
                        "package c; public class Sub extends t.Base { public void hook(int x) { } }");
        final Path metadata = dir.resolve("metadata.json");
        Files.writeString(metadata, """
                { "label": "Example classpath", "version": "2026.12",
                  "artifacts": [ { "file": "consumer.jar", "name": "Consumer", "version": "1.0",
                                   "sourceUrlTemplate": "https://example.com/src/{path}#L{line}" } ],
                  "missing": [ { "name": "Private", "reason": "private repository" } ] }
                """);
        final Path config = dir.resolve("bytesearch.json");
        Files.writeString(config, """
                { "ignore": [ { "target": "t/Api#other", "reason": "fix pending" } ] }
                """);
        return baseArgs(scenario, "--metadata", metadata.toString(), "--config", config.toString(),
                "--show-ignored", "--format", format);
    }

    private static void assertGolden(Path golden, String actual) throws Exception {
        if (System.getenv("BYTESEARCH_UPDATE_GOLDEN") != null) {
            Files.createDirectories(golden.getParent());
            Files.writeString(golden, actual, StandardCharsets.UTF_8);
        }
        assertEquals(Files.readString(golden, StandardCharsets.UTF_8).replace("\r\n", "\n"), actual);
    }

    /** Replaces the values that change between runs: tool version, hashes and timings. */
    private static String normalize(String json) {
        final JsonObject report = JsonParser.parseString(json).getAsJsonObject();
        report.addProperty("toolVersion", "<version>");
        report.add("timingsMs", new JsonObject());
        final JsonArray inputs = report.getAsJsonArray("inputs");
        for (final JsonElement input : inputs) {
            input.getAsJsonObject().addProperty("sha256", "<sha256>");
        }
        return new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(report)
                + "\n";
    }
}
