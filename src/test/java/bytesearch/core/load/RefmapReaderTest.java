package bytesearch.core.load;

import bytesearch.core.model.Artifact;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SPEC §A5: Mixin refmaps. */
class RefmapReaderTest {

    @Test
    void recognisesForgeAndFabricNames() {
        assertTrue(RefmapReader.isCandidate("mixins.example.refmap.json"));
        assertTrue(RefmapReader.isCandidate("assets/example-refmap.json"));
        assertFalse(RefmapReader.isCandidate("mixins.example.json"));
    }

    @Test
    void readsMappingsAndIgnoresDataContexts() {
        final Artifact artifact = Artifact.synthetic("example");
        final Diagnostics diagnostics = new Diagnostics();
        read(artifact, diagnostics, """
                {
                  "mappings": { "c/Mixin": { "tick": "Lt/Machine;func_1_a()V", "count": 3 } },
                  "data": { "searge": { "c/Mixin": { "keep": "func_2_b" } } }
                }
                """);
        assertEquals(Map.of("c/Mixin", Map.of("tick", "Lt/Machine;func_1_a()V", "count", "3")),
                artifact.getRefmap());
        assertNull(artifact.remap("c/Mixin", "keep"));
        assertTrue(diagnostics.warnings().isEmpty(), diagnostics.warnings().toString());
    }

    @Test
    void firstRefmapWinsForTheSameString() {
        final Artifact artifact = Artifact.synthetic("example");
        final Diagnostics diagnostics = new Diagnostics();
        read(artifact, diagnostics, "{ \"mappings\": { \"c/Mixin\": { \"tick\": \"first\" } } }");
        read(artifact, diagnostics, "{ \"mappings\": { \"c/Mixin\": { \"tick\": \"second\" } } }");
        assertEquals("first", artifact.remap("c/Mixin", "tick"));
    }

    @Test
    void malformedRefmapsAreWarnedAboutAndSkipped() {
        final Artifact artifact = Artifact.synthetic("example");
        final Diagnostics diagnostics = new Diagnostics();
        read(artifact, diagnostics, "{ not json");
        read(artifact, diagnostics, "{ \"data\": { } }");
        assertTrue(artifact.getRefmap().isEmpty());
        assertEquals(2, diagnostics.warnings().size(), diagnostics.warnings().toString());
    }

    private static void read(Artifact artifact, Diagnostics diagnostics, String json) {
        RefmapReader.read("mixins.example.refmap.json", json.getBytes(StandardCharsets.UTF_8), artifact, diagnostics);
    }
}
