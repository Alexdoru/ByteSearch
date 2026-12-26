package bytesearch.core.load;

import bytesearch.core.model.Artifact;
import bytesearch.support.Fixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArtifactLoaderTest {

    @TempDir
    Path dir;

    @Test
    void nestedJarsBecomeChildArtifacts() throws Exception {
        final Path inner = Fixture.writeJar(dir.resolve("inner.jar"),
                Fixture.compile(dir, 17, List.of(), List.of("package lib; public class Lib { }")));
        final Map<String, byte[]> outerEntries = new LinkedHashMap<>(
                Fixture.compile(dir, 17, List.of(), List.of("package app; public class App { }")));
        outerEntries.put("META-INF/jars/inner.jar", Files.readAllBytes(inner));
        final Path outer = Fixture.writeJar(dir.resolve("outer.jar"), outerEntries);

        final Artifact artifact = new ArtifactLoader(new Diagnostics()).load(outer);
        assertNotNull(artifact.find("app/App"));
        assertNull(artifact.find("lib/Lib"));
        assertEquals(1, artifact.getChildren().size());
        final Artifact child = artifact.getChildren().get(0);
        assertEquals("inner", child.getName());
        assertEquals("outer.jar!/META-INF/jars/inner.jar", child.getOrigin());
        assertSame(artifact, child.getParent());
        assertNotNull(child.find("lib/Lib"));
        assertEquals(64, child.getSha256().length());
    }

    @Test
    void unparseableClassIsSkippedWithAWarning() {
        final Map<String, byte[]> entries = new LinkedHashMap<>(
                Fixture.compile(dir, 17, List.of(), List.of("package app; public class App { }")));
        entries.put("app/Broken.class", new byte[] {(byte) 0xCA, (byte) 0xFE, 1, 2, 3});
        final Diagnostics diagnostics = new Diagnostics();
        final Artifact artifact = new ArtifactLoader(diagnostics).load(Fixture.writeJar(dir.resolve("a.jar"), entries));
        assertNotNull(artifact.find("app/App"));
        assertEquals(1, artifact.classes().size());
        assertEquals(1, diagnostics.warnings().size());
        assertTrue(diagnostics.warnings().get(0).contains("a.jar!/app/Broken.class"), diagnostics.warnings().get(0));
    }

    @Test
    void multiReleaseVariantsAndDescriptorsAreNotIndexed() {
        final Map<String, byte[]> compiled = Fixture.compile(dir, 17, List.of(), List.of("package app; public class App { }"));
        final Map<String, byte[]> entries = new LinkedHashMap<>(compiled);
        entries.put("META-INF/versions/17/app/App.class", compiled.get("app/App.class"));
        entries.put("module-info.class", new byte[] {1});
        final Diagnostics diagnostics = new Diagnostics();
        final Artifact artifact = new ArtifactLoader(diagnostics).load(Fixture.writeJar(dir.resolve("a.jar"), entries));
        assertEquals(1, artifact.classes().size());
        assertEquals(List.of(), diagnostics.warnings());
    }
}
