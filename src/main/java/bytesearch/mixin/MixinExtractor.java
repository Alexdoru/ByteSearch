package bytesearch.mixin;

import bytesearch.core.model.AnnotationInfo;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.FieldInfo;
import bytesearch.core.model.MethodInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Derives {@link MixinInfo} from a class's stored annotations. */
public final class MixinExtractor {

    private static final String DEFAULT_SHADOW_PREFIX = "shadow$";

    private MixinExtractor() {
    }

    /** @return null if the class isn't annotated with @Mixin */
    public static MixinInfo extract(ClassInfo info) {
        final AnnotationInfo mixin = find(info.getAnnotations(), MixinAnnotations.MIXIN);
        if (mixin == null) {
            return null;
        }
        final boolean remap = remap(mixin, true);
        final List<String> targets = new ArrayList<>();
        for (final Object value : list(mixin.values().get("value"))) {
            if (value instanceof AnnotationInfo.TypeValue type && type.desc().startsWith("L")) {
                targets.add(type.desc().substring(1, type.desc().length() - 1));
            }
        }
        for (final Object value : list(mixin.values().get("targets"))) {
            if (value instanceof String name && !name.isBlank()) {
                final String mapped = remap ? info.getArtifact().remap(info.getName(), name) : null;
                targets.add((mapped == null ? name : mapped).trim().replace('.', '/'));
            }
        }
        final List<MixinInfo.Shadow> shadows = new ArrayList<>();
        final List<MixinInfo.Overwrite> overwrites = new ArrayList<>();
        final List<MixinInfo.Accessor> accessors = new ArrayList<>();
        final List<MixinInfo.Injector> injectors = new ArrayList<>();
        for (final FieldInfo field : info.getFields()) {
            final AnnotationInfo shadow = find(field.annotations(), MixinAnnotations.SHADOW);
            if (shadow != null) {
                shadows.add(new MixinInfo.Shadow(field, true, prefix(shadow), strings(shadow.values().get("aliases")), find(field.annotations(), MixinAnnotations.DYNAMIC) != null));
            }
        }
        for (final MethodInfo method : info.getMethods()) {
            final boolean dynamic = find(method.annotations(), MixinAnnotations.DYNAMIC) != null;
            for (final AnnotationInfo annotation : method.annotations()) {
                final Map<String, Object> values = annotation.values();
                switch (annotation.desc()) {
                    case MixinAnnotations.SHADOW -> shadows.add(new MixinInfo.Shadow(method, false, prefix(annotation),
                            strings(values.get("aliases")), dynamic));
                    case MixinAnnotations.OVERWRITE -> overwrites.add(new MixinInfo.Overwrite(method,
                            strings(values.get("aliases")), dynamic));
                    case MixinAnnotations.ACCESSOR -> accessors.add(new MixinInfo.Accessor(method, false,
                            nonEmpty(values.get("value")), remap(annotation, remap), dynamic));
                    case MixinAnnotations.INVOKER -> accessors.add(new MixinInfo.Accessor(method, true,
                            nonEmpty(values.get("value")), remap(annotation, remap), dynamic));
                    default -> {
                        if (MixinAnnotations.isInjector(annotation)) {
                            injectors.add(injector(method, annotation, remap, dynamic));
                        }
                    }
                }
            }
        }
        return new MixinInfo(info, targets, find(info.getAnnotations(), MixinAnnotations.PSEUDO) != null,
                mixin.values().get("priority") instanceof Integer priority ? priority : null,
                remap, shadows, overwrites, accessors, injectors);
    }

    private static MixinInfo.Injector injector(MethodInfo method, AnnotationInfo annotation, boolean mixinRemap, boolean dynamic) {
        final Map<String, Object> values = annotation.values();
        final boolean remap = remap(annotation, mixinRemap);
        final List<MixinInfo.Desc> descs = new ArrayList<>();
        for (final Object value : list(values.get("target"))) {
            if (value instanceof AnnotationInfo desc) {
                descs.add(desc(desc));
            }
        }
        final List<MixinInfo.At> ats = new ArrayList<>();
        for (final Object value : list(values.get("at"))) {
            if (value instanceof AnnotationInfo at) {
                ats.add(at(at, remap));
            }
        }
        return new MixinInfo.Injector(method, MixinAnnotations.simpleName(annotation.desc()),
                strings(values.get("method")), descs, ats, definitions(method, remap),
                values.get("require") instanceof Integer require ? require : null, remap, dynamic);
    }

    private static List<MixinInfo.Definition> definitions(MethodInfo method, boolean injectorRemap) {
        final List<MixinInfo.Definition> definitions = new ArrayList<>();
        for (final AnnotationInfo annotation : method.annotations()) {
            if (annotation.desc().equals(MixinAnnotations.DEFINITION)) {
                definitions.add(definition(annotation, injectorRemap));
            } else if (annotation.desc().equals(MixinAnnotations.DEFINITIONS)) {
                for (final Object value : list(annotation.values().get("value"))) {
                    if (value instanceof AnnotationInfo nested) {
                        definitions.add(definition(nested, injectorRemap));
                    }
                }
            }
        }
        return definitions;
    }

    private static MixinInfo.Definition definition(AnnotationInfo definition, boolean injectorRemap) {
        final Map<String, Object> values = definition.values();
        final List<String> types = new ArrayList<>();
        for (final Object value : list(values.get("type"))) {
            if (value instanceof AnnotationInfo.TypeValue type) {
                types.add(type.desc());
            }
        }
        return new MixinInfo.Definition(String.valueOf(values.get("id")), strings(values.get("method")),
                strings(values.get("field")), types, !list(values.get("local")).isEmpty(),
                remap(definition, injectorRemap));
    }

    private static MixinInfo.Desc desc(AnnotationInfo desc) {
        final Map<String, Object> values = desc.values();
        final String owner = values.get("owner") instanceof AnnotationInfo.TypeValue type
                && type.desc().startsWith("L") ? type.desc().substring(1, type.desc().length() - 1) : null;
        final StringBuilder descriptor = new StringBuilder("(");
        for (final Object arg : list(values.get("args"))) {
            if (arg instanceof AnnotationInfo.TypeValue type) {
                descriptor.append(type.desc());
            }
        }
        descriptor.append(')');
        descriptor.append(values.get("ret") instanceof AnnotationInfo.TypeValue ret ? ret.desc() : "V");
        return new MixinInfo.Desc(owner, String.valueOf(values.get("value")), descriptor.toString());
    }

    private static MixinInfo.At at(AnnotationInfo at, boolean injectorRemap) {
        final Map<String, Object> values = at.values();
        return new MixinInfo.At(
                values.get("value") instanceof String value ? value : "",
                values.get("target") instanceof String target ? target : "",
                values.get("opcode") instanceof Integer opcode ? opcode : -1,
                values.get("ordinal") instanceof Integer ordinal ? ordinal : -1,
                remap(at, injectorRemap));
    }

    /** An explicit {@code remap} wins; otherwise the enclosing annotation's setting applies. */
    private static boolean remap(AnnotationInfo annotation, boolean inherited) {
        return annotation.values().get("remap") instanceof Boolean remap ? remap : inherited;
    }

    private static String prefix(AnnotationInfo shadow) {
        return shadow.values().get("prefix") instanceof String prefix ? prefix : DEFAULT_SHADOW_PREFIX;
    }

    private static String nonEmpty(Object value) {
        return value instanceof String string && !string.isEmpty() ? string : null;
    }

    private static List<String> strings(Object value) {
        final List<String> result = new ArrayList<>();
        for (final Object item : list(value)) {
            if (item instanceof String string) {
                result.add(string);
            }
        }
        return result;
    }

    /** Annotation arrays are Lists, but a single value may be stored unwrapped. */
    private static List<?> list(Object value) {
        if (value == null) {
            return List.of();
        }
        return value instanceof List<?> list ? list : List.of(value);
    }

    private static AnnotationInfo find(List<AnnotationInfo> annotations, String desc) {
        for (final AnnotationInfo annotation : annotations) {
            if (annotation.desc().equals(desc)) {
                return annotation;
            }
        }
        return null;
    }
}
