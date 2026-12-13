package bytesearch.mixin;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.MixinConfig;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Which mixin config registers each mixin class; used only for reports (SPEC §A5). */
public final class MixinRegistry {

    private final Map<String, String> registrations = new HashMap<>();

    public MixinRegistry(List<Artifact> artifacts) {
        for (final Artifact artifact : artifacts) {
            for (final MixinConfig config : artifact.getMixinConfigs()) {
                register(config, config.mixins(), "mixins");
                register(config, config.client(), "client");
                register(config, config.server(), "server");
            }
        }
    }

    private void register(MixinConfig config, List<String> names, String section) {
        for (final String name : names) {
            registrations.putIfAbsent((config.pkg() + "." + name).replace('.', '/'), config.file() + " (" + section + ")");
        }
    }

    /** A short note for reports, e.g. "registered in mixins.example.json (client)". */
    public String describe(String mixinClass) {
        final String registration = registrations.get(mixinClass);
        return registration == null ? "not registered in a mixin config" : "registered in " + registration;
    }
}
