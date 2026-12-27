package bytesearch.mixin;

import bytesearch.core.model.AnnotationInfo;

import java.util.List;
import java.util.Set;

/** The Mixin and MixinExtras annotations ByteSearch understands (SPEC §A5). Extend the lists here. */
public final class MixinAnnotations {

    public static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    public static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";
    public static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    public static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    public static final String UNIQUE = "Lorg/spongepowered/asm/mixin/Unique;";
    public static final String DYNAMIC = "Lorg/spongepowered/asm/mixin/Dynamic;";
    public static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    public static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    public static final String DEFINITION = "Lcom/llamalad7/mixinextras/expression/Definition;";
    public static final String DEFINITIONS = "Lcom/llamalad7/mixinextras/expression/Definitions;";

    /** Packages (internal names) whose annotations can be injectors; sub-packages included (MixinExtras v2, wrapoperation). */
    public static final List<String> INJECTOR_PACKAGES = List.of(
            "org/spongepowered/asm/mixin/injection/",
            "com/llamalad7/mixinextras/injector/");

    /** Recognised but not evaluated (v1 limitation: @Local captures, @Share). */
    public static final List<String> SUGAR_PACKAGES = List.of("com/llamalad7/mixinextras/sugar/");

    /** Annotations in the injector packages that are not injectors themselves. */
    private static final Set<String> NOT_INJECTORS = Set.of("At", "Desc", "Slice", "Constant", "Coerce", "Group",
            "Surrogate", "Next", "Desc$List", "Descriptors");

    private MixinAnnotations() {
    }

    public static boolean isInjector(AnnotationInfo annotation) {
        final String desc = annotation.desc();
        for (final String pkg : INJECTOR_PACKAGES) {
            if (desc.startsWith("L" + pkg)) {
                final String simple = desc.substring(desc.lastIndexOf('/') + 1, desc.length() - 1);
                return !NOT_INJECTORS.contains(simple)
                        && (annotation.values().containsKey("method") || annotation.values().containsKey("target"));
            }
        }
        return false;
    }

    public static String simpleName(String desc) {
        return desc.substring(desc.lastIndexOf('/') + 1, desc.length() - 1);
    }
}
