package bytesearch.mixin;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.Descriptors;
import bytesearch.core.model.FieldInfo;
import bytesearch.core.model.MemberInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.model.RefRole;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.model.Via;
import bytesearch.core.world.World;
import bytesearch.report.FindingCode;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Checks one mixin against one of its target classes in one world (SPEC §A4.5). Thread-safe. */
public final class MixinChecker {

    public static final String INVALID_MIXIN = "org.spongepowered.asm.mixin.transformer.throwables.InvalidMixinException";
    public static final String INVALID_INJECTION = "org.spongepowered.asm.mixin.injection.throwables.InvalidInjectionException";
    public static final String INVALID_ACCESSOR = "org.spongepowered.asm.mixin.gen.throwables.InvalidAccessorException";

    private static final Set<String> INVOKE_POINTS = Set.of("INVOKE", "INVOKE_ASSIGN", "INVOKE_STRING");
    private static final int MAX_DEPTH = 64;

    private final World world;

    public MixinChecker(World world) {
        this.world = world;
    }

    public Result check(MixinInfo mixin, String targetClass) {
        final ClassInfo target = world.find(targetClass);
        final List<MixinProblem> problems = new ArrayList<>();
        if (target == null) {
            if (!world.isDefinitelyMissing(targetClass)) {
                return new Result(problems, true);
            }
            problems.add(new MixinProblem(FindingCode.MIXIN_TARGET_CLASS_NOT_FOUND, null, targetClass,
                    "Mixin target class " + targetClass + " not found" + (mixin.pseudo() ? " (@Pseudo mixin)" : ""),
                    mixin.pseudo(), key(FindingCode.MIXIN_TARGET_CLASS_NOT_FOUND, null, "", targetClass),
                    mixin.pseudo() ? null : INVALID_MIXIN));
            return new Result(problems, false);
        }
        mixin.shadows().forEach(shadow -> checkShadow(shadow, target, problems));
        mixin.overwrites().forEach(overwrite -> checkOverwrite(overwrite, target, problems));
        mixin.accessors().forEach(accessor -> checkAccessor(mixin, accessor, target, problems));
        mixin.injectors().forEach(injector -> checkInjector(mixin, injector, target, problems));
        return new Result(problems, false);
    }

    private void checkShadow(MixinInfo.Shadow shadow, ClassInfo target, List<MixinProblem> problems) {
        final MemberInfo member = shadow.member();
        if (shadow.dynamic() || lookup(target, shadow.field(), shadow.candidateNames(), member.desc()) != Lookup.NOT_FOUND) {
            return;
        }
        final String kind = shadow.field() ? "field" : "method";
        final String targetMember = target.getName() + "." + shadow.candidateNames().get(0) + " " + member.desc();
        problems.add(new MixinProblem(FindingCode.MIXIN_SHADOW_TARGET_NOT_FOUND, member, targetMember,
                "@Shadow " + kind + " " + shadow.candidateNames().get(0) + " " + member.desc() + " not found in "
                        + target.getName(),
                false, key(FindingCode.MIXIN_SHADOW_TARGET_NOT_FOUND, member, "", target.getName()), INVALID_MIXIN));
    }

    private void checkOverwrite(MixinInfo.Overwrite overwrite, ClassInfo target, List<MixinProblem> problems) {
        if (overwrite.dynamic()) {
            return;
        }
        final MethodInfo method = overwrite.method();
        final List<String> names = new ArrayList<>();
        names.add(method.name());
        names.addAll(overwrite.aliases());
        for (final String name : names) {
            if (target.findMethod(name, method.desc()) != null) {
                return;
            }
        }
        problems.add(new MixinProblem(FindingCode.MIXIN_OVERWRITE_TARGET_NOT_FOUND, method,
                target.getName() + "." + method.name() + " " + method.desc(),
                "@Overwrite target method " + method.name() + " " + method.desc() + " not found in " + target.getName(),
                false, key(FindingCode.MIXIN_OVERWRITE_TARGET_NOT_FOUND, method, "", target.getName()), INVALID_MIXIN));
    }

    private void checkAccessor(MixinInfo mixin, MixinInfo.Accessor accessor, ClassInfo target,
                               List<MixinProblem> problems) {
        if (accessor.dynamic()) {
            return;
        }
        final MethodInfo method = accessor.method();
        final List<String> rawNames = accessor.explicitName() != null
                ? List.of(accessor.explicitName())
                : inflect(method.name(), accessor.invoker() ? List.of("call", "invoke") : List.of("get", "is", "set"));
        final List<String> names = rawNames.stream()
                .map(name -> {
                    final String mapped = mixin.remap(name, accessor.remap());
                    return mapped.equals(name) ? name : memberName(mapped);
                })
                .toList();
        final String problem = accessor.invoker()
                ? invokerProblem(accessor, names, target)
                : accessorProblem(accessor, names, target);
        if (problem == null) {
            return;
        }
        problems.add(new MixinProblem(FindingCode.MIXIN_ACCESSOR_TARGET_NOT_FOUND, method, target.getName(),
                (accessor.invoker() ? "@Invoker " : "@Accessor ") + method.name() + method.desc() + ": " + problem
                        + (names.equals(rawNames) ? "" : " (remapped from " + String.join(" / ", rawNames) + ")"),
                false, key(FindingCode.MIXIN_ACCESSOR_TARGET_NOT_FOUND, method, "", target.getName()),
                INVALID_ACCESSOR));
    }

    /** Refmap entries for accessors are member selectors such as {@code field_1_a:I}; only the name is needed. */
    private static String memberName(String reference) {
        try {
            final String name = MemberSelector.parse(reference).getName();
            return name != null ? name : reference;
        } catch (IllegalArgumentException e) {
            return reference;
        }
    }

    private String accessorProblem(MixinInfo.Accessor accessor, List<String> names, ClassInfo target) {
        final MethodInfo method = accessor.method();
        final Type type = Type.getMethodType(method.desc());
        final String fieldDesc;
        if (type.getArgumentTypes().length == 0) {
            fieldDesc = type.getReturnType().getDescriptor();
        } else if (type.getArgumentTypes().length == 1 && type.getReturnType() == Type.VOID_TYPE) {
            fieldDesc = type.getArgumentTypes()[0].getDescriptor();
        } else {
            fieldDesc = null;
        }
        if (fieldDesc != null && lookup(target, true, names, fieldDesc) != Lookup.NOT_FOUND) {
            return null;
        }
        final FieldInfo sameName = findFieldByName(target, names);
        if (sameName != null) {
            return fieldDesc == null ? null : "field " + target.getName() + "." + sameName.name() + " is "
                    + sameName.desc() + ", incompatible with " + fieldDesc;
        }
        return "field " + String.join(" / ", names) + " not found in " + target.getName();
    }

    private String invokerProblem(MixinInfo.Accessor accessor, List<String> names, ClassInfo target) {
        final MethodInfo method = accessor.method();
        final String explicit = accessor.explicitName();
        final boolean constructor = "<init>".equals(explicit)
                || explicit == null && (method.name().startsWith("new") || method.name().startsWith("create"));
        if (constructor) {
            final String ctorDesc = Type.getMethodDescriptor(Type.VOID_TYPE, Type.getArgumentTypes(method.desc()));
            return target.findMethod("<init>", ctorDesc) != null ? null
                    : "constructor " + target.getName() + ".<init> " + ctorDesc + " not found";
        }
        if (lookup(target, false, names, method.desc()) != Lookup.NOT_FOUND) {
            return null;
        }
        return "method " + String.join(" / ", names) + " " + method.desc() + " not found in " + target.getName();
    }

    /** Mixin derives a target name from an accessor name: getFoo -> foo, then Foo as written (for getFOO -> FOO). */
    private static List<String> inflect(String accessorName, List<String> prefixes) {
        for (final String prefix : prefixes) {
            if (accessorName.length() > prefix.length() && accessorName.startsWith(prefix)
                    && Character.isUpperCase(accessorName.charAt(prefix.length()))) {
                final String rest = accessorName.substring(prefix.length());
                final String decapitalized = rest.substring(0, 1).toLowerCase(Locale.ROOT) + rest.substring(1);
                return decapitalized.equals(rest) ? List.of(rest) : List.of(decapitalized, rest);
            }
        }
        return List.of(accessorName);
    }

    private void checkInjector(MixinInfo mixin, MixinInfo.Injector injector, ClassInfo target,
                               List<MixinProblem> problems) {
        final MethodInfo method = injector.method();
        final boolean soft = injector.require() != null && injector.require() == 0;
        final String label = "@" + injector.annotation();
        final Set<MethodInfo> matched = new LinkedHashSet<>();
        final List<String> described = new ArrayList<>();
        boolean anyValidSelector = false;
        for (final String raw : injector.methodSelectors()) {
            final String text = mixin.remap(raw, injector.remap());
            described.add(describe(raw, text));
            final MemberSelector selector;
            try {
                selector = MemberSelector.parse(text);
            } catch (IllegalArgumentException e) {
                problems.add(invalid(method, label, text, e.getMessage(), target));
                continue;
            }
            anyValidSelector = true;
            for (final MethodInfo candidate : target.getMethods()) {
                if (selector.matches(target.getName(), candidate.name(), candidate.desc())) {
                    matched.add(candidate);
                }
            }
        }
        for (final MixinInfo.Desc desc : injector.targetDescs()) {
            anyValidSelector = true;
            if (desc.owner() != null && !desc.owner().equals(target.getName())) {
                continue;
            }
            final MethodInfo candidate = target.findMethod(desc.name(), desc.desc());
            if (candidate != null) {
                matched.add(candidate);
            }
        }
        final String descs = injector.targetDescs().isEmpty() ? "" : " " + injector.targetDescs();
        final String selectors = String.join(", ", injector.methodSelectors()) + descs;
        if (anyValidSelector && matched.isEmpty() && !injector.dynamic()) {
            problems.add(new MixinProblem(FindingCode.MIXIN_TARGET_METHOD_NOT_FOUND, method, target.getName(),
                    label + " selector " + String.join(", ", described) + descs + " matches no method in "
                            + target.getName() + (soft ? " (require = 0)" : ""),
                    soft, key(FindingCode.MIXIN_TARGET_METHOD_NOT_FOUND, method, selectors, target.getName()),
                    soft ? null : INVALID_INJECTION));
            return;
        }
        for (final MixinInfo.At at : injector.ats()) {
            checkAt(mixin, at, injector, matched, target, soft, label, problems);
        }
        final Map<String, List<MixinInfo.Definition>> definitions = new LinkedHashMap<>();
        for (final MixinInfo.Definition definition : injector.definitions()) {
            definitions.computeIfAbsent(definition.id(), id -> new ArrayList<>()).add(definition);
        }
        definitions.forEach((id, alternatives) ->
                checkDefinition(mixin, id, alternatives, injector, matched, target, soft, problems));
    }

    private void checkDefinition(MixinInfo mixin, String id, List<MixinInfo.Definition> alternatives,
                                 MixinInfo.Injector injector, Set<MethodInfo> matched, ClassInfo target, boolean soft,
                                 List<MixinProblem> problems) {
        final MethodInfo method = injector.method();
        final String label = "@Definition \"" + id + "\"";
        final List<Predicate<Reference>> matchers = new ArrayList<>();
        final List<String> targets = new ArrayList<>();
        final List<String> described = new ArrayList<>();
        boolean undecidable = false;
        for (final MixinInfo.Definition definition : alternatives) {
            undecidable |= definition.local();
            for (final boolean field : new boolean[]{false, true}) {
                final String kind = field ? "field" : "method";
                for (final String raw : field ? definition.fields() : definition.methods()) {
                    final String text = mixin.remap(raw, definition.remap());
                    try {
                        final MemberSelector selector = MemberSelector.parse(text);
                        matchers.add(ref -> (field ? isFieldAccess(ref) : isMethodUse(ref))
                                && selector.matches(ref.owner(), ref.name(), ref.desc()));
                        targets.add(text);
                        described.add(kind + " " + describe(raw, text));
                    } catch (IllegalArgumentException e) {
                        problems.add(invalid(method, label + " " + kind, text, e.getMessage(), target));
                        undecidable = true;
                    }
                }
            }
            for (final String type : definition.types()) {
                final String className = Descriptors.descriptorClass(type);
                if (className == null) {
                    undecidable = true;
                    continue;
                }
                matchers.add(ref -> isTypeUse(ref) && ref.owner().equals(className));
                targets.add(className);
                described.add("type " + className);
            }
        }
        if (undecidable || matchers.isEmpty() || matched.isEmpty() || injector.dynamic()) {
            return;
        }
        for (final MethodInfo candidate : matched) {
            for (final Reference ref : target.references(candidate)) {
                if (matchers.stream().anyMatch(matcher -> matcher.test(ref))) {
                    return;
                }
            }
        }
        final List<String> names = matched.stream().map(m -> m.name() + m.desc()).toList();
        problems.add(new MixinProblem(FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND, method, targets.get(0),
                label + ": " + String.join(" / ", described) + " matches no instruction in " + target.getName() + "."
                        + String.join(", ", names) + (soft ? " (require = 0)" : ""),
                soft, key(FindingCode.MIXIN_DEFINITION_TARGET_NOT_FOUND, method, id, target.getName()),
                soft ? null : INVALID_INJECTION));
    }

    private static boolean isFieldAccess(Reference ref) {
        return ref.kind() == ReferenceKind.FIELD_ACCESS && ref.via() == Via.DIRECT;
    }

    private static boolean isMethodUse(Reference ref) {
        return ref.kind() == ReferenceKind.METHOD_CALL && ref.via() == Via.DIRECT
                || isMethodReference(ref) && ref.opcode() != Opcodes.H_NEWINVOKESPECIAL;
    }

    private static boolean isTypeUse(Reference ref) {
        // NOP marks catch types, which aren't instructions
        return ref.kind() == ReferenceKind.TYPE && ref.opcode() != Opcodes.NOP
                && (ref.via() == Via.DIRECT || ref.via() == Via.LDC)
                || isMethodReference(ref) && ref.opcode() == Opcodes.H_NEWINVOKESPECIAL;
    }

    private static boolean isMethodReference(Reference ref) {
        return ref.kind() == ReferenceKind.METHOD_HANDLE && ref.lambdaSite() && ref.role() == RefRole.BSM_ARG;
    }

    private void checkAt(MixinInfo mixin, MixinInfo.At at, MixinInfo.Injector injector, Set<MethodInfo> matched,
                         ClassInfo target, boolean soft, String label, List<MixinProblem> problems) {
        final String value = at.value();
        final boolean invoke = INVOKE_POINTS.contains(value);
        if (!invoke && !value.equals("FIELD") && !value.equals("NEW") || at.target().isEmpty()) {
            return;
        }
        final MethodInfo method = injector.method();
        final String atTarget = mixin.remap(at.target(), at.remap());
        final String atText = "@At(\"" + value + "\", target = " + describe(at.target(), atTarget)
                + (at.ordinal() >= 0 ? ", ordinal = " + at.ordinal() : "")
                + (at.opcode() >= 0 ? ", opcode = " + at.opcode() : "") + ")";
        final InstructionMatcher instructionMatcher;
        try {
            instructionMatcher = InstructionMatcher.of(value, atTarget, at.opcode());
        } catch (IllegalArgumentException e) {
            problems.add(invalid(method, label + " " + atText, atTarget, e.getMessage(), target));
            return;
        }
        if (matched.isEmpty() || injector.dynamic()) {
            return;
        }
        for (final MethodInfo candidate : matched) {
            int count = 0;
            for (final Reference ref : target.references(candidate)) {
                if (instructionMatcher.matches(ref)) {
                    count++;
                }
            }
            if (count > Math.max(at.ordinal(), 0)) {
                return;
            }
        }
        final List<String> names = matched.stream().map(m -> m.name() + m.desc()).toList();
        problems.add(new MixinProblem(FindingCode.MIXIN_AT_TARGET_NOT_FOUND, method, atTarget,
                label + " " + atText + " matches no instruction in " + target.getName() + "."
                        + String.join(", ", names) + (soft ? " (require = 0)" : ""),
                soft, key(FindingCode.MIXIN_AT_TARGET_NOT_FOUND, method,
                        value + "|" + at.target() + "|" + at.ordinal() + "|" + at.opcode(), target.getName()),
                soft ? null : INVALID_INJECTION));
    }

    private static String describe(String raw, String remapped) {
        return "\"" + raw + "\"" + (raw.equals(remapped) ? "" : " (remapped to \"" + remapped + "\")");
    }

    private static MixinProblem invalid(MethodInfo method, String label, String text, String reason, ClassInfo target) {
        return new MixinProblem(FindingCode.MIXIN_SELECTOR_INVALID, method, target.getName(),
                "Cannot parse " + label + " selector \"" + text + "\": " + reason, true,
                key(FindingCode.MIXIN_SELECTOR_INVALID, method, label + text, target.getName()), null);
    }

    private static String key(FindingCode code, MemberInfo member, String detail, String targetClass) {
        return code + "|" + (member == null ? "" : member.name() + member.desc()) + "|" + detail + "|" + targetClass;
    }

    /**
     * Looks a member up in the target and its supertypes. Lenient on purpose: a member that moved to a superclass
     * still counts as found.
     */
    private Lookup lookup(ClassInfo target, boolean field, List<String> names, String desc) {
        ClassInfo current = target;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            for (final String name : names) {
                if (field ? current.findField(name, desc) != null : current.findMethod(name, desc) != null) {
                    return Lookup.FOUND;
                }
            }
            if (!field) {
                for (final String itf : current.getInterfaces()) {
                    final ClassInfo itfInfo = world.find(itf);
                    if (itfInfo == null) {
                        return Lookup.UNKNOWN;
                    }
                    for (final String name : names) {
                        if (itfInfo.findMethod(name, desc) != null) {
                            return Lookup.FOUND;
                        }
                    }
                }
            }
            if (current.getSuperName() == null) {
                return Lookup.NOT_FOUND;
            }
            current = world.find(current.getSuperName());
            if (current == null) {
                return Lookup.UNKNOWN;
            }
        }
        return Lookup.UNKNOWN;
    }

    private FieldInfo findFieldByName(ClassInfo target, List<String> names) {
        ClassInfo current = target;
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++) {
            for (final FieldInfo field : current.getFields()) {
                if (names.contains(field.name())) {
                    return field;
                }
            }
            current = current.getSuperName() == null ? null : world.find(current.getSuperName());
        }
        return null;
    }

    private enum Lookup {
        FOUND,
        NOT_FOUND,
        UNKNOWN
    }

    /** @param targetUnknown the target class isn't in the world and isn't known to be missing */
    public record Result(List<MixinProblem> problems, boolean targetUnknown) {
    }

    /** Matches the instructions an {@code @At} point targets, using a method's stored references. */
    record InstructionMatcher(String value, MemberSelector selector, String newClass, int opcode) {

        static InstructionMatcher of(String value, String target, int opcode) {
            if (value.equals("NEW")) {
                return new InstructionMatcher(value, null, newClass(target), opcode);
            }
            return new InstructionMatcher(value, MemberSelector.parse(target), null, opcode);
        }

        private static String newClass(String target) {
            final String t = target.replaceAll("\\s", "");
            if (t.startsWith("(")) {
                final Type returnType = Type.getMethodType(t).getReturnType();
                if (returnType.getSort() != Type.OBJECT) {
                    throw new IllegalArgumentException("constructor descriptor must return a class: " + t);
                }
                return returnType.getInternalName();
            }
            if (t.startsWith("L") && t.endsWith(";")) {
                return t.substring(1, t.length() - 1);
            }
            return t.replace('.', '/');
        }

        boolean matches(Reference ref) {
            if (ref.via() != Via.DIRECT) {
                return false;
            }
            if (newClass != null) {
                return ref.kind() == ReferenceKind.TYPE && ref.opcode() == Opcodes.NEW && ref.owner().equals(newClass);
            }
            final boolean field = value.equals("FIELD");
            if (ref.kind() != (field ? ReferenceKind.FIELD_ACCESS : ReferenceKind.METHOD_CALL)) {
                return false;
            }
            if (field && opcode >= 0 && ref.opcode() != opcode) {
                return false;
            }
            return selector.matches(ref.owner(), ref.name(), ref.desc());
        }
    }
}
