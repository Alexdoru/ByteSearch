package bytesearch.core.model;

import java.util.List;

/**
 * A mixin config JSON found in an artifact (SPEC §A5): the mixin classes it registers, by section.
 *
 * @param file    entry name in the jar
 * @param pkg     the config's "package", dotted
 * @param mixins  class names relative to the package, as written
 */
public record MixinConfig(String file, String pkg, List<String> mixins, List<String> client, List<String> server) {

    public MixinConfig {
        mixins = List.copyOf(mixins);
        client = List.copyOf(client);
        server = List.copyOf(server);
    }

    /** The section ("mixins", "client" or "server") registering the class, or null. */
    public String sectionOf(String internalName) {
        if (contains(mixins, internalName)) {
            return "mixins";
        }
        if (contains(client, internalName)) {
            return "client";
        }
        return contains(server, internalName) ? "server" : null;
    }

    private boolean contains(List<String> names, String internalName) {
        for (final String name : names) {
            if ((pkg + "." + name).replace('.', '/').equals(internalName)) {
                return true;
            }
        }
        return false;
    }
}
