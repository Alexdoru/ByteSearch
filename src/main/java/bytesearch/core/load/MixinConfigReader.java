package bytesearch.core.load;

import bytesearch.core.model.MixinConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Recognises mixin config JSONs (SPEC §A5): {@code mixins.*.json}, {@code *.mixins.json}, or any JSON at the jar
 * root with a "package" and a "mixins"/"client"/"server" array.
 */
final class MixinConfigReader {

    private MixinConfigReader() {
    }

    static boolean isCandidate(String entryName) {
        final String simple = entryName.substring(entryName.lastIndexOf('/') + 1);
        return !entryName.contains("/") || simple.startsWith("mixins.") || simple.endsWith(".mixins.json");
    }

    /** @return null if the entry isn't a mixin config */
    static MixinConfig read(String entryName, byte[] bytes) {
        final JsonElement root;
        try {
            root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            return null;
        }
        if (!root.isJsonObject()) {
            return null;
        }
        final JsonObject object = root.getAsJsonObject();
        final JsonElement pkg = object.get("package");
        if (pkg == null || !pkg.isJsonPrimitive()) {
            return null;
        }
        final List<String> mixins = strings(object.get("mixins"));
        final List<String> client = strings(object.get("client"));
        final List<String> server = strings(object.get("server"));
        if (mixins == null && client == null && server == null) {
            return null;
        }
        return new MixinConfig(entryName, pkg.getAsString(), orEmpty(mixins), orEmpty(client), orEmpty(server));
    }

    private static List<String> strings(JsonElement element) {
        if (element == null || !element.isJsonArray()) {
            return null;
        }
        final List<String> result = new ArrayList<>();
        final JsonArray array = element.getAsJsonArray();
        for (final JsonElement item : array) {
            if (item.isJsonPrimitive()) {
                result.add(item.getAsString());
            }
        }
        return result;
    }

    private static List<String> orEmpty(List<String> list) {
        return list == null ? List.of() : list;
    }
}
