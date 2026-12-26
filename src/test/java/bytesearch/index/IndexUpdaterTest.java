package bytesearch.index;

import bytesearch.ToolInfo;
import bytesearch.cli.Main;
import bytesearch.support.Fixture;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** update-index (SPEC §A6.4, §A9 item 5): updating index(A, B, C) with B' must equal index(A, B', C). */
class IndexUpdaterTest {

    private static final String API = """
            package a;
            public class Api { public static void gone() { } public static int field; }
            """;
    private static final String API_NEW = "package a; public class Api { }";
    private static final String REFLECT = """
            package a;
            public class Reflect {
                public static java.lang.reflect.Field findField(Class<?> type, String name) { return null; }
            }
            """;

    @TempDir
    Path dir;

    private Path config;
    private Path platformJar;
    private Path apiNewJar;
    private Path releasedJar;
    private Path oldMetadata;
    private Path newMetadata;
    private Path oldIndex;
    private Path fullIndex;

    private record Result(int exitCode, String out, String err) {
    }

    private static Result cli(String... args) {
        final StringWriter out = new StringWriter();
        final StringWriter err = new StringWriter();
        final int exitCode = Main.run(args, new PrintWriter(out, true), new PrintWriter(err, true));
        return new Result(exitCode, out.toString(), err.toString());
    }

    private static Result ok(String... args) {
        final Result result = cli(args);
        assertEquals(0, result.exitCode(), result.out() + result.err());
        return result;
    }

    @BeforeEach
    void buildIndexes() throws Exception {
        final Path apiJar = Fixture.writeJar(dir.resolve("old/A.jar"), Fixture.compile(dir, 17, List.of(),
                List.of(API, REFLECT)));
        apiNewJar = Fixture.writeJar(dir.resolve("change/A-new.jar"), Fixture.compile(dir, 17, List.of(),
                List.of(API_NEW, REFLECT)));
        final List<Path> api = List.of(apiJar);
        writeWithNested(dir.resolve("old/B-1.0.jar"),
                List.of("package b; public class UseB { void use() { a.Api.gone(); } }"),
                "inner-a.jar", "package ia; public class InnerA { }", api);
        releasedJar = writeWithNested(dir.resolve("new/B-2.0.jar"), List.of("""
                        package b;
                        public class UseB { void use() { a.Api.gone(); a.Reflect.findField(a.Api.class, "field"); } }
                        """),
                "inner-b.jar", "package ib; public class InnerB { void use() { a.Api.gone(); } }", api);
        Fixture.writeJar(dir.resolve("old/C.jar"), Fixture.compile(dir, 17, api,
                List.of("package c; public class UseC { int read() { return a.Api.field; } }")));
        Files.copy(apiJar, dir.resolve("new/A.jar"));
        Files.copy(dir.resolve("old/C.jar"), dir.resolve("new/C.jar"));
        platformJar = Fixture.writeJar(dir.resolve("platform/plat.jar"), Fixture.compile(dir, 17, List.of(),
                List.of("package plat; public class Base { }")));

        config = dir.resolve("bytesearch.json");
        Files.writeString(config, """
                { "reflectionApis": [ { "owner": "a/Reflect", "name": "findField", "kind": "field",
                                        "classArg": 0, "nameArgs": [1] } ] }
                """);
        oldMetadata = metadata("old.json", """
                { "label": "Pack", "version": "1",
                  "artifacts": [ { "file": "A.jar", "name": "A", "version": "1" },
                                 { "file": "B-1.0.jar", "name": "B", "version": "1.0" },
                                 { "file": "C.jar", "name": "C", "version": "1" } ],
                  "missing": [ { "name": "Private", "reason": "private repository" } ] }
                """);
        newMetadata = metadata("new.json", """
                { "label": "Pack", "version": "2",
                  "artifacts": [ { "file": "A.jar", "name": "A", "version": "1" },
                                 { "file": "B-2.0.jar", "name": "B", "version": "2.0",
                                   "sourceUrlTemplate": "https://example.com/b/{path}#L{line}",
                                   "attributes": { "side": "BOTH" } },
                                 { "file": "C.jar", "name": "C", "version": "1" } ],
                  "missing": [ { "name": "Other", "version": "3" } ] }
                """);
        oldIndex = index(dir.resolve("old"), oldMetadata, dir.resolve("old.bsindex"));
        fullIndex = index(dir.resolve("new"), newMetadata, dir.resolve("full/deps.bsindex"));
    }

    private Path writeWithNested(Path jar, List<String> sources, String innerName, String innerSource,
                                 List<Path> classpath) {
        final Map<String, byte[]> entries = new LinkedHashMap<>(Fixture.compile(dir, 17, classpath, sources));
        final Path inner = Fixture.writeJar(dir.resolve("inner/" + innerName),
                Fixture.compile(dir, 17, classpath, List.of(innerSource)));
        entries.put("META-INF/jars/" + innerName, Fixture.readAll(inner));
        return Fixture.writeJar(jar, entries);
    }

    private Path metadata(String name, String json) throws Exception {
        final Path file = dir.resolve(name);
        Files.writeString(file, json);
        return file;
    }

    private Path index(Path classpath, Path metadata, Path out) {
        ok("index", "--classpath", classpath.toString(), "--platform", platformJar.toString(),
                "--metadata", metadata.toString(), "--config", config.toString(), "--out", out.toString());
        return out;
    }

    /** @param out null to replace the old index */
    private Result update(Path out, String... extra) {
        final List<String> args = new ArrayList<>(List.of("update-index", "--index", oldIndex.toString(),
                "--new", releasedJar.toString()));
        if (out != null) {
            args.addAll(List.of("--out", out.toString()));
        }
        args.addAll(List.of(extra));
        return cli(args.toArray(String[]::new));
    }

    private static IndexHeader withoutCreated(IndexHeader header) {
        return new IndexHeader(header.formatVersion(), header.toolVersion(), "", header.label(), header.version(),
                header.missing(), header.reflectionApis());
    }

    private void assertSameAsFullBuild(Path updated) {
        final IndexSummary expected = IndexFormat.current().summary(fullIndex);
        final IndexSummary actual = IndexFormat.current().summary(updated);
        assertEquals(withoutCreated(expected.header()), withoutCreated(actual.header()));
        assertEquals(expected.entries(), actual.entries());
        final IndexData expectedData = IndexFormat.current().read(fullIndex, entry -> true);
        final IndexData actualData = IndexFormat.current().read(updated, entry -> true);
        IndexAssertions.assertSameArtifacts(expectedData.classpath(), actualData.classpath());
        IndexAssertions.assertSameArtifacts(expectedData.platform(), actualData.platform());
    }

    private JsonObject check(Path index) {
        final Result result = cli("check-linkage", "--index", index.toString(), "--new", apiNewJar.toString(),
                "--reflection", "--mixins", "--annotations", "--config", config.toString(), "--format", "json");
        assertEquals(1, result.exitCode(), result.err());
        return JsonParser.parseString(result.out()).getAsJsonObject();
    }

    @Test
    void updatingGivesTheSameIndexAsAFullBuild() throws Exception {
        final Path updated = dir.resolve("updated/deps.bsindex");
        final Path info = dir.resolve("updated/deps.json");
        final Result result = update(updated, "--metadata", newMetadata.toString(), "--info-out", info.toString());
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Replaced B 1.0 [B-1.0.jar] with 2.0 [B-2.0.jar]"), result.out());
        assertTrue(result.out().contains("[timing] write: "), result.out());
        assertTrue(result.out().contains("Updated " + oldIndex), result.out());
        assertFalse(result.out().contains("warning"), result.out());

        assertSameAsFullBuild(updated);
        assertEquals(ok("index-info", "--json", updated.toString()).out(), Files.readString(info));

        final JsonObject expected = check(fullIndex);
        final JsonObject actual = check(updated);
        for (final String key : List.of("findings", "counts", "inputs", "label", "missing")) {
            assertEquals(expected.get(key), actual.get(key), key);
        }
        final String findings = actual.get("findings").toString();
        assertTrue(findings.contains("REFLECTION_FIELD_MISSING") && findings.contains("ib/InnerB"), findings);
    }

    @Test
    void withoutOutTheIndexFileIsReplaced() throws Exception {
        final Path inPlace = dir.resolve("in-place/deps.bsindex");
        Files.createDirectories(inPlace.getParent());
        Files.copy(oldIndex, inPlace, StandardCopyOption.REPLACE_EXISTING);
        oldIndex = inPlace;
        final Result result = update(null, "--metadata", newMetadata.toString());
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Updated " + inPlace + " into " + inPlace), result.out());
        assertSameAsFullBuild(inPlace);
        try (var files = Files.list(inPlace.getParent())) {
            assertEquals(List.of(inPlace), files.toList());
        }
    }

    @Test
    void outMayNameTheInputFile() throws Exception {
        final Path inPlace = dir.resolve("full2/deps.bsindex");
        Files.createDirectories(inPlace.getParent());
        Files.copy(oldIndex, inPlace, StandardCopyOption.REPLACE_EXISTING);
        oldIndex = inPlace;
        assertEquals(0, update(inPlace, "--metadata", newMetadata.toString(), "--no-log").exitCode());
        assertSameAsFullBuild(inPlace);
    }

    @Test
    void headerIsKeptFromTheIndexUnlessTheMetadataHasIt() throws Exception {
        final Path onlyB = metadata("only-b.json", """
                { "artifacts": [ { "file": "B-2.0.jar", "name": "B", "version": "2.0" } ] }
                """);
        final Path kept = dir.resolve("kept.bsindex");
        assertEquals(0, update(kept, "--metadata", onlyB.toString()).exitCode());
        final IndexHeader keptHeader = IndexFormat.current().summary(kept).header();
        assertEquals("Pack", keptHeader.label());
        assertEquals("1", keptHeader.version());
        assertEquals("Private", keptHeader.missing().get(0).name());
        assertEquals(IndexFormat.current().summary(oldIndex).header().reflectionApis(), keptHeader.reflectionApis());

        final Path noneMissing = metadata("none-missing.json", """
                { "version": "3", "artifacts": [ { "file": "B-2.0.jar", "name": "B" } ], "missing": [] }
                """);
        final Path cleared = dir.resolve("cleared.bsindex");
        assertEquals(0, update(cleared, "--metadata", noneMissing.toString()).exitCode());
        final IndexHeader clearedHeader = IndexFormat.current().summary(cleared).header();
        assertEquals("Pack", clearedHeader.label());
        assertEquals("3", clearedHeader.version());
        assertEquals(List.of(), clearedHeader.missing());
    }

    @Test
    void unmatchedMetadataEntriesOfOtherArtifactsAreStillReported() throws Exception {
        final Path stray = metadata("stray.json", """
                { "artifacts": [ { "file": "B-2.0.jar", "name": "B" }, { "file": "A.jar", "name": "A" },
                                 { "file": "Gone.jar", "name": "Gone" } ] }
                """);
        final Result result = update(dir.resolve("stray.bsindex"), "--metadata", stray.toString());
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("warning: Metadata entry for Gone.jar (Gone) matches no jar"), result.out());
        assertFalse(result.out().contains("A.jar (A)"), result.out());
    }

    @Test
    void jarsThatReplaceNoClasspathArtifactAreRefused() throws Exception {
        final Path out = dir.resolve("refused.bsindex");
        final Result unnamed = update(out);
        assertEquals(2, unnamed.exitCode());
        assertTrue(unnamed.err().contains("B-2.0.jar is named \"B-2.0\", which matches no classpath artifact"),
                unnamed.err());

        final Result platform = cli("update-index", "--index", oldIndex.toString(), "--new", platformJar.toString(),
                "--out", out.toString());
        assertEquals(2, platform.exitCode());
        assertTrue(platform.err().contains("named \"plat\", which is a platform artifact"), platform.err());

        final Path copy = Files.copy(releasedJar, dir.resolve("new/B-copy.jar"));
        final Path twice = metadata("twice.json", """
                { "artifacts": [ { "file": "B-2.0.jar", "name": "B" }, { "file": "B-copy.jar", "name": "B" } ] }
                """);
        final Result duplicate = cli("update-index", "--index", oldIndex.toString(), "--new", releasedJar.toString(),
                copy.toString(),
                "--metadata", twice.toString(), "--out", out.toString());
        assertEquals(2, duplicate.exitCode());
        assertTrue(duplicate.err().contains("are both named \"B\""), duplicate.err());
        assertFalse(Files.exists(out));
    }

    @Test
    void indexFilesOfAnotherToolVersionAreRefused() {
        final IndexData data = IndexFormat.current().read(oldIndex, entry -> true);
        final IndexHeader header = data.header();
        final Path other = dir.resolve("other.bsindex");
        IndexFormat.current().write(new IndexData(new IndexHeader(header.formatVersion(), "0.0.0-other",
                header.created(), header.label(), header.version(), header.missing(), header.reflectionApis()),
                data.classpath(), data.platform()), other);
        final Result result = cli("update-index", "--index", other.toString(), "--new", releasedJar.toString(),
                "--metadata", newMetadata.toString(), "--out", dir.resolve("out.bsindex").toString());
        assertEquals(2, result.exitCode());
        assertTrue(result.err().contains("written by bytesearch 0.0.0-other, this is bytesearch "
                + ToolInfo.version()), result.err());
    }

    @Test
    void fullBuildOptionsAreUsageErrors() {
        for (final String option : List.of("--classpath", "-cp", "--platform", "--config")) {
            final Result result = update(dir.resolve("out.bsindex"), "--metadata", newMetadata.toString(),
                    option, dir.resolve("new").toString());
            assertEquals(2, result.exitCode(), option);
            assertTrue(result.err().contains("give the jars that replace index artifacts with --new")
                    && result.err().contains("full build with index"), result.err());
        }
        assertEquals(2, cli("update-index", "--index", oldIndex.toString(), "--out", "x.bsindex").exitCode());
        assertEquals(2, cli("update-index", "--new", releasedJar.toString(), "--out", "x.bsindex").exitCode());
        assertEquals(2, cli("update-index", oldIndex.toString(), releasedJar.toString()).exitCode());
    }
}
