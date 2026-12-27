package bytesearch.mixin;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MemberInfo;
import bytesearch.core.model.MethodInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * The Mixin metadata of one mixin class (SPEC §A5), derived from its stored annotations. Every {@code remap} flag is
 * the effective one: an annotation without an explicit {@code remap} inherits it from the enclosing one.
 *
 * @param targets internal names of the target classes, already remapped
 */
public record MixinInfo(ClassInfo mixinClass, List<String> targets, boolean pseudo, Integer priority, boolean remap,
                        List<Shadow> shadows, List<Overwrite> overwrites, List<Accessor> accessors,
                        List<Injector> injectors) {

    /** The refmap's translation of an annotation string when remapping applies; the string itself otherwise. */
    public String remap(String reference, boolean remapped) {
        if (!remapped) {
            return reference;
        }
        final String mapped = mixinClass.getArtifact().remap(mixinClass.getName(), reference);
        return mapped == null ? reference : mapped;
    }

    /** A @Shadow field or method. */
    public record Shadow(MemberInfo member, boolean field, String prefix, List<String> aliases, boolean dynamic) {

        /** The names to look for in the target: the member name without its prefix, then the aliases. */
        public List<String> candidateNames() {
            final List<String> names = new ArrayList<>();
            final String name = member.name();
            names.add(name.startsWith(prefix) ? name.substring(prefix.length()) : name);
            names.addAll(aliases);
            return names;
        }
    }

    public record Overwrite(MethodInfo method, List<String> aliases, boolean dynamic) {
    }

    /** An @Accessor (invoker false) or @Invoker method; explicitName is the annotation value, or null. */
    public record Accessor(MethodInfo method, boolean invoker, String explicitName, boolean remap, boolean dynamic) {
    }

    /**
     * An injector annotation (@Inject, @Redirect, MixinExtras' @WrapOperation, ...).
     *
     * @param require the explicit {@code require} value, or null when not set
     */
    public record Injector(MethodInfo method, String annotation, List<String> methodSelectors, List<Desc> targetDescs,
                           List<At> ats, List<Definition> definitions, Integer require, boolean remap,
                           boolean dynamic) {
    }

    /** An {@code @Desc} selector; owner null means the target class. */
    public record Desc(String owner, String name, String desc) {
    }

    /** @param opcode -1 when not set; ordinal -1 when not set */
    public record At(String value, String target, int opcode, int ordinal, boolean remap) {
    }

    /**
     * A MixinExtras {@code @Definition}. Several may share an id; their values are then alternatives.
     *
     * @param types descriptors
     * @param local whether it has {@code local} values, which aren't evaluated
     */
    public record Definition(String id, List<String> methods, List<String> fields, List<String> types, boolean local,
                             boolean remap) {
    }
}
