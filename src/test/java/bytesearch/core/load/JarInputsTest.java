package bytesearch.core.load;

import bytesearch.support.Fixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JarInputsTest {

    @TempDir
    Path dir;

    @Test
    void directoriesAreScannedNonRecursivelyUnlessSuffixed() throws Exception {
        final Path b = Fixture.writeJar(dir.resolve("mods/b.jar"), Map.of());
        final Path a = Fixture.writeJar(dir.resolve("mods/a.zip"), Map.of());
        final Path nested = Fixture.writeJar(dir.resolve("mods/sub/c.jar"), Map.of());
        Files.writeString(dir.resolve("mods/readme.txt"), "x");

        assertEquals(List.of(a, b), JarInputs.expand(List.of(dir.resolve("mods").toString())));
        assertEquals(List.of(a, b, nested), JarInputs.expand(List.of(dir.resolve("mods") + "/**")));
        assertEquals(List.of(b), JarInputs.expand(List.of(b.toString())));
    }

    @Test
    void missingPathIsAUsageError() {
        assertThrows(UsageException.class, () -> JarInputs.expand(List.of(dir.resolve("nope.jar").toString())));
        assertThrows(UsageException.class, () -> JarInputs.expand(List.of(dir.resolve("nope") + "/**")));
    }
}
