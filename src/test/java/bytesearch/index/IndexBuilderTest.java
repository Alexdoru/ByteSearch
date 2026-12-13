package bytesearch.index;

import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.model.Artifact;
import bytesearch.support.Fixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexBuilderTest {

    @TempDir
    Path dir;

    private final ByteArrayOutputStream log = new ByteArrayOutputStream();

    private Path jar(String file, String source) {
        return Fixture.writeJar(dir.resolve(file), Fixture.compile(17, List.of(), List.of(source)));
    }

    private IndexBuilder.Result build(Path previous, Path out, Path metadata, Path config) {
        return new IndexBuilder(new PrintStream(log, true, StandardCharsets.UTF_8)).run(new IndexBuilder.Options(
                List.of(dir.resolve("cp").toString()), List.of(), metadata,
                config == null ? List.of() : List.of(config), previous, out, null));
    }

    private static IndexData read(Path file) {
        return IndexFormat.current().read(file, entry -> true);
    }

    @Test
    void unchangedJarsAreTakenFromThePreviousIndex() {
        jar("cp/a.jar", "package a; public class A { public void m() { } }");
        jar("cp/b.jar", "package b; public class B { }");
        final Path index = dir.resolve("deps.bsindex");
        assertEquals(0, build(null, index, null, null).reused());

        jar("cp/b.jar", "package b; public class B { public int added; }");
        final IndexBuilder.Result result = build(index, index, null, null);
        assertEquals(1, result.reused());
        assertEquals(2, result.info().artifacts());

        final Path fresh = dir.resolve("fresh.bsindex");
        build(null, fresh, null, null);
        IndexAssertions.assertSameArtifacts(read(fresh).classpath(), read(index).classpath());
    }

    @Test
    void reusedJarGetsItsNewFileNameAndMetadata() throws Exception {
        jar("cp/a-1.0.jar", "package a; public class A { }");
        final Path index = dir.resolve("deps.bsindex");
        build(null, index, null, null);

        Files.move(dir.resolve("cp/a-1.0.jar"), dir.resolve("cp/a-renamed.jar"));
        final Path metadata = dir.resolve("metadata.json");
        Files.writeString(metadata, """
                { "label": "L", "artifacts": [ { "file": "a-renamed.jar", "name": "A", "version": "2.0" } ] }
                """);
        final Path next = dir.resolve("next.bsindex");
        assertEquals(1, build(index, next, metadata, null).reused());
        final Artifact artifact = read(next).classpath().get(0);
        assertEquals("a-renamed.jar", artifact.getFileName());
        assertEquals("a-renamed.jar", artifact.getOrigin());
        assertEquals("A", artifact.getName());
        assertEquals("2.0", artifact.getVersion());
        assertEquals("L", read(next).header().label());
    }

    @Test
    void previousIndexOfAnotherToolVersionIsNotReused() {
        final Path a = jar("cp/a.jar", "package a; public class A { }");
        final Artifact artifact = new ArtifactLoader(new Diagnostics()).load(a);
        final Path previous = dir.resolve("old.bsindex");
        IndexFormat.current().write(new IndexData(new IndexHeader(BinaryIndexFormat.FORMAT_VERSION, "0.0.0-other",
                "2026-01-01T00:00:00Z", null, null, List.of(), "[]"), List.of(artifact), List.of()), previous);
        assertEquals(0, build(previous, dir.resolve("new.bsindex"), null, null).reused());
        assertTrue(log.toString(StandardCharsets.UTF_8).contains("written by bytesearch 0.0.0-other"), log.toString());
    }

    @Test
    void previousIndexOfAnotherFormatIsNotReused() {
        final Path a = jar("cp/a.jar", "package a; public class A { }");
        final Artifact artifact = new ArtifactLoader(new Diagnostics()).load(a);
        final Path previous = dir.resolve("old.bsindex");
        IndexFormat.current().write(new IndexData(new IndexHeader(99, "9.0", "2026-01-01T00:00:00Z", null, null,
                List.of(), "[]"), List.of(artifact), List.of()), previous);
        final IndexBuilder.Result result = build(previous, dir.resolve("new.bsindex"), null, null);
        assertEquals(0, result.reused());
        assertEquals(1, result.info().artifacts());
        assertTrue(log.toString(StandardCharsets.UTF_8).contains("format version 99"), log.toString());
    }

    @Test
    void previousIndexWithOtherReflectionApisIsNotReused() throws Exception {
        jar("cp/a.jar", "package a; public class A { }");
        final Path index = dir.resolve("deps.bsindex");
        build(null, index, null, null);
        final Path config = dir.resolve("bytesearch.json");
        Files.writeString(config, """
                { "reflectionApis": [ { "owner": "a/A", "name": "find", "classArg": 0, "nameArgs": [1] } ] }
                """);
        assertEquals(0, build(index, dir.resolve("next.bsindex"), null, config).reused());
        assertTrue(log.toString(StandardCharsets.UTF_8).contains("other reflectionApis"), log.toString());
    }
}
