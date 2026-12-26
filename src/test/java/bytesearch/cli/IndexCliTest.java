package bytesearch.cli;

import bytesearch.ToolInfo;
import bytesearch.support.Fixture;
import bytesearch.support.Scenario;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexCliTest {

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
                .old("package t; public class Api { public static void gone() { } public static void kept() { } }")
                .newer("package t; public class Api { public static void kept() { } }")
                .consumer("package c; public class User { void use() { t.Api.gone(); t.Api.kept(); } }");
    }

    private Path index(Scenario scenario, String... extra) {
        final Path index = dir.resolve("deps.bsindex");
        final List<String> args = new java.util.ArrayList<>(List.of("index", "--classpath",
                scenario.classpathDir().toString(), "--out", index.toString()));
        args.addAll(List.of(extra));
        final Result result = cli(args.toArray(String[]::new));
        assertEquals(0, result.exitCode(), result.err());
        return index;
    }

    @Test
    void checkingAgainstAnIndexGivesTheSameReportAsTheJars() {
        final Scenario scenario = brokenScenario();
        final Path info = dir.resolve("info/deps.json");
        final Path index = index(scenario, "--info-out", info.toString());
        final Result viaJars = cli("check-linkage", "--classpath", scenario.classpathDir().toString(),
                "--new", scenario.newJar().toString());
        final Result viaIndex = cli("check-linkage", "--index", index.toString(),
                "--new", scenario.newJar().toString());
        assertEquals(1, viaIndex.exitCode(), viaIndex.err());
        assertEquals(viaJars.out(), viaIndex.out());
        assertTrue(viaIndex.out().contains("MISSING_METHOD"), viaIndex.out());

        final JsonObject json = JsonParser.parseString(cli("check-linkage", "--index", index.toString(),
                "--new", scenario.newJar().toString(), "--format", "json").out()).getAsJsonObject();
        assertEquals("deps.bsindex", json.getAsJsonObject("index").get("file").getAsString());
        assertEquals(2, json.getAsJsonObject("index").get("formatVersion").getAsInt());
    }

    @Test
    void infoJsonDescribesTheIndexFile() throws Exception {
        final Scenario scenario = brokenScenario();
        final Path metadata = dir.resolve("metadata.json");
        Files.writeString(metadata, """
                { "label": "Example", "version": "2026.12", "artifacts": [],
                  "missing": [ { "name": "Private", "reason": "private repository" } ] }
                """);
        final Path info = dir.resolve("deps.json");
        final Path index = index(scenario, "--metadata", metadata.toString(), "--info-out", info.toString());
        final JsonObject json = JsonParser.parseString(Files.readString(info)).getAsJsonObject();
        assertEquals(2, json.get("formatVersion").getAsInt());
        assertEquals(ToolInfo.version(), json.get("toolVersion").getAsString());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(index))),
                json.get("sha256").getAsString());
        assertEquals("Example", json.get("label").getAsString());
        assertEquals("2026.12", json.get("version").getAsString());
        assertEquals(2, json.get("artifacts").getAsInt());
        assertEquals("Private", json.getAsJsonArray("missing").get(0).getAsString());
        assertTrue(json.has("created"));

        assertEquals(Files.readString(info), cli("index-info", "--json", index.toString()).out());
        final Result text = cli("index-info", index.toString());
        assertEquals(0, text.exitCode(), text.err());
        assertTrue(text.out().contains("index format version 2, written by bytesearch " + ToolInfo.version()),
                text.out());
        assertTrue(text.out().contains("Classpath: Example 2026.12"), text.out());
        assertTrue(text.out().contains("Missing: Private (private repository)"), text.out());
        assertTrue(text.out().contains("[consumer.jar]") && text.out().contains("[target.jar]"), text.out());

        final Result report = cli("check-linkage", "--index", index.toString(), "--new",
                scenario.newJar().toString(), "--format", "markdown");
        assertTrue(report.out().contains("Example") && report.out().contains("Private"), report.out());
    }

    @Test
    void progressGoesToStandardOutputWhenReportsGoToFiles() {
        final Scenario scenario = brokenScenario();
        final Path index = dir.resolve("deps.bsindex");
        final Result indexed = cli("index", "--classpath", scenario.classpathDir().toString(),
                "--out", index.toString());
        assertEquals(0, indexed.exitCode(), indexed.err());
        assertTrue(indexed.out().contains("[timing] load: "), indexed.out());
        assertTrue(indexed.out().contains("[timing] write: "), indexed.out());
        assertTrue(indexed.out().contains("deps.bsindex: index format version 2"), indexed.out());
        assertTrue(indexed.out().contains("[consumer.jar]"), indexed.out());

        final Path report = dir.resolve("report.json");
        final Result checked = cli("check-linkage", "--index", index.toString(), "--new",
                scenario.newJar().toString(), "--format", "json", "--output", report.toString());
        assertEquals(1, checked.exitCode(), checked.err());
        assertTrue(checked.out().contains("deps.bsindex: index format version 2"), checked.out());
        assertTrue(checked.out().contains("[timing] index: "), checked.out());
        assertTrue(checked.out().contains("Parsed jars:"), checked.out());
        assertTrue(checked.out().contains("target-new"), checked.out());
        assertTrue(checked.out().contains("[timing] analysis: "), checked.out());
        assertTrue(checked.out().contains("[timing] total: "), checked.out());
        assertTrue(Files.exists(report));

        final Result onStdout = cli("check-linkage", "--index", index.toString(), "--new",
                scenario.newJar().toString());
        assertTrue(onStdout.out().startsWith("ByteSearch check-linkage:"), onStdout.out());
        assertTrue(onStdout.err().contains("[timing] total: "), onStdout.err());
    }

    @Test
    void noLogSilencesTheProgress() {
        final Scenario scenario = brokenScenario();
        final Path index = dir.resolve("deps.bsindex");
        final Result indexed = cli("index", "--classpath", scenario.classpathDir().toString(),
                "--out", index.toString(), "--no-log");
        assertEquals(0, indexed.exitCode(), indexed.err());
        assertTrue(indexed.out().startsWith("Indexed 2 artifacts"), indexed.out());
        assertTrue(!indexed.out().contains("[timing]") && indexed.err().isEmpty(), indexed.out() + indexed.err());

        final Result checked = cli("check-linkage", "--index", index.toString(), "--new",
                scenario.newJar().toString(), "--format", "json", "--output", dir.resolve("r.json").toString(),
                "--no-log");
        assertEquals(1, checked.exitCode(), checked.err());
        assertEquals("", checked.out());
        assertEquals("", checked.err());
    }

    @Test
    void jarsReplaceIndexArtifactsWithTheSameName() {
        final Scenario scenario = brokenScenario();
        final Path index = index(scenario);
        final Path fixed = Fixture.writeJar(dir.resolve("fixed/consumer.jar"), Fixture.compile(dir, 17,
                List.of(scenario.oldJar()), List.of("package c; public class User { void use() { t.Api.kept(); } }")));
        final Result result = cli("check-linkage", "--index", index.toString(), "--classpath",
                fixed.toString(), "--new", scenario.newJar().toString(), "--format", "json");
        assertEquals(0, result.exitCode(), result.err());
        final JsonObject json = JsonParser.parseString(result.out()).getAsJsonObject();
        assertEquals(0, json.getAsJsonObject("counts").get("errors").getAsInt());
        assertEquals(1, json.getAsJsonArray("inputs").asList().stream()
                .filter(i -> i.getAsJsonObject().get("name").getAsString().equals("consumer")).count());
    }

    @Test
    void reflectionApisMustHaveBeenIndexed() throws Exception {
        final Scenario scenario = brokenScenario();
        final Path config = dir.resolve("bytesearch.json");
        Files.writeString(config, """
                { "reflectionApis": [ { "owner": "lib/Reflect", "name": "findField", "kind": "field",
                                        "classArg": 0, "nameArgs": [1] } ] }
                """);
        final Path withoutApi = index(scenario);
        final Result refused = cli("check-linkage", "--index", withoutApi.toString(), "--new",
                scenario.newJar().toString(), "--reflection", "--config", config.toString());
        assertEquals(2, refused.exitCode(), refused.err());
        assertTrue(refused.err().contains("was built without the reflectionApis lib/Reflect.findField"),
                refused.err());
        assertEquals(1, cli("check-linkage", "--index", withoutApi.toString(), "--new",
                scenario.newJar().toString(), "--config", config.toString()).exitCode());

        final Path withApi = index(scenario, "--config", config.toString());
        final Result checked = cli("check-linkage", "--index", withApi.toString(), "--new",
                scenario.newJar().toString(), "--reflection", "--config", config.toString());
        assertEquals(1, checked.exitCode(), checked.err());
    }

    @Test
    void unreadableIndexFilesExitTwo() throws Exception {
        final Scenario scenario = brokenScenario();
        final Path index = index(scenario);
        final Path foreign = dir.resolve("foreign.bsindex");
        Files.writeString(foreign, "something else");
        final Result notIndex = cli("check-linkage", "--index", foreign.toString(), "--new",
                scenario.newJar().toString());
        assertEquals(2, notIndex.exitCode());
        assertTrue(notIndex.err().contains("not a ByteSearch index file"), notIndex.err());

        final byte[] bytes = Files.readAllBytes(index);
        ByteBuffer.wrap(bytes).putInt(8, 99);
        final Path future = dir.resolve("future.bsindex");
        Files.write(future, bytes);
        final Result otherFormat = cli("index-info", future.toString());
        assertEquals(2, otherFormat.exitCode());
        assertTrue(otherFormat.err().contains("format version 99")
                && otherFormat.err().contains("needs bytesearch " + ToolInfo.version()), otherFormat.err());

        assertEquals(2, cli("check-linkage", "--new", scenario.newJar().toString()).exitCode());
        assertEquals(2, cli("index", "--classpath", scenario.classpathDir().toString()).exitCode());
    }
}
