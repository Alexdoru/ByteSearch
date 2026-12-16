package bytesearch.core.load;

import bytesearch.core.model.Artifact;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Reads Mixin refmaps (SPEC §A5): {@code mixins.x.refmap.json}, or {@code x-refmap.json} as Fabric names them.
 * Only the top-level "mappings" are used; per-environment "data" contexts are not.
 */
final class RefmapReader {

    private RefmapReader() {
    }

    static boolean isCandidate(String entryName) {
        return entryName.endsWith("refmap.json");
    }

    static void read(String entryName, byte[] bytes, Artifact artifact, Diagnostics diagnostics) {
        final JsonElement root;
        try {
            root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            diagnostics.warn("Cannot read refmap " + artifact.getOrigin() + "!/" + entryName + ": " + e.getMessage());
            return;
        }
        if (!root.isJsonObject() || !(root.getAsJsonObject().get("mappings") instanceof JsonObject mappings)) {
            diagnostics.warn("Refmap " + artifact.getOrigin() + "!/" + entryName + " has no \"mappings\" object");
            return;
        }
        for (final Map.Entry<String, JsonElement> mixin : mappings.entrySet()) {
            if (!(mixin.getValue() instanceof JsonObject entries)) {
                continue;
            }
            for (final Map.Entry<String, JsonElement> entry : entries.entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    artifact.addRefmapEntry(mixin.getKey(), entry.getKey(), entry.getValue().getAsString());
                }
            }
        }
    }
}
