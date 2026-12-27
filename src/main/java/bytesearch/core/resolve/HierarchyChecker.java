package bytesearch.core.resolve;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.resolve.Resolution.Resolved;
import bytesearch.core.world.Trace;
import bytesearch.core.world.World;
import bytesearch.report.FindingCode;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Class-loading problems of a class with its supertypes (SPEC §A4.3), in one world. Thread-safe. */
public final class HierarchyChecker {

    private static final String VERIFY_ERROR = "java.lang.VerifyError";
    private static final int MAX_DEPTH = 256;

    private final World world;
    private final Resolver resolver;

    public HierarchyChecker(Resolver resolver) {
        this.resolver = resolver;
        this.world = resolver.getWorld();
    }

    /**
     * FINAL_CLASS_EXTENDED, FINAL_METHOD_OVERRIDDEN, DEFAULT_METHOD_CONFLICT and ABSTRACT_NOT_IMPLEMENTED problems
     * of the class.
     */
    public List<Problem> problems(ClassInfo c) {
        final List<Problem> problems = new ArrayList<>();
        final Trace trace = world.newTrace();
        if (!c.isInterface() && c.getSuperName() != null) {
            final ClassInfo superclass = world.find(c.getSuperName(), trace);
            if (superclass != null && superclass.isFinal() && !superclass.isInterface()) {
                problems.add(new Problem(FindingCode.FINAL_CLASS_EXTENDED, null, superclass, superclass.getName(),
                        "Superclass " + superclass.getName() + " is final", VERIFY_ERROR));
            }
        }
        for (final MethodInfo method : c.getMethods()) {
            if (!canOverride(method)) {
                continue;
            }
            final Overridden finalMethod = findFinalOverridden(c, method, trace);
            if (finalMethod != null) {
                problems.add(new Problem(FindingCode.FINAL_METHOD_OVERRIDDEN, method, finalMethod.declaring(),
                        finalMethod.method().display(),
                        c.getName() + "." + method.name() + " " + method.desc() + " overrides final method "
                                + finalMethod.method().display(), VERIFY_ERROR));
            }
        }
        if (!c.isInterface() && !c.isAbstract()) {
            final Set<String> conflicting = new HashSet<>();
            for (final List<MethodInfo> conflict : conflictingDefaultMethods(c, trace)) {
                conflicting.add(signature(conflict.get(0)));
                problems.add(defaultMethodConflict(c, conflict, trace));
            }
            problems.addAll(unimplementedAbstractMethods(c, conflicting, trace));
        }
        return problems;
    }

    private Overridden findFinalOverridden(ClassInfo c, MethodInfo method, Trace trace) {
        ClassInfo current = c.getSuperName() == null ? null : world.find(c.getSuperName(), trace);
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++) {
            final MethodInfo candidate = current.findMethod(method.name(), method.desc());
            if (candidate != null && candidate.isFinal() && isOverridableFrom(candidate, current, c)) {
                return new Overridden(current, candidate, false);
            }
            current = current.getSuperName() == null ? null : world.find(current.getSuperName(), trace);
        }
        return null;
    }

    /** The groups of maximally-specific default methods with the same signature that no class method overrides. */
    private List<List<MethodInfo>> conflictingDefaultMethods(ClassInfo c, Trace trace) {
        final Resolver.Superinterfaces superinterfaces = resolver.superinterfaces(c, trace);
        if (superinterfaces.missing() != null) {
            return List.of();
        }
        final Map<String, List<MethodInfo>> defaults = new LinkedHashMap<>();
        for (final ClassInfo itf : superinterfaces.interfaces()) {
            for (final MethodInfo method : itf.getMethods()) {
                if (canOverride(method) && !method.isAbstract()) {
                    defaults.computeIfAbsent(signature(method), key -> new ArrayList<>(1)).add(method);
                }
            }
        }
        final List<List<MethodInfo>> conflicts = new ArrayList<>();
        for (final List<MethodInfo> methods : defaults.values()) {
            if (methods.size() < 2) {
                continue;
            }
            final String name = methods.get(0).name();
            final String desc = methods.get(0).desc();
            if (isDeclaredByClass(c, name, desc, trace)) {
                continue;
            }
            final List<ClassInfo> declaring = superinterfaces.interfaces().stream()
                    .filter(itf -> {
                        final MethodInfo method = itf.findMethod(name, desc);
                        return method != null && canOverride(method);
                    })
                    .toList();
            final List<MethodInfo> conflict = resolver.withoutShadowed(declaring, trace).stream()
                    .map(itf -> itf.findMethod(name, desc))
                    .filter(method -> !method.isAbstract())
                    .toList();
            if (conflict.size() > 1) {
                conflicts.add(conflict);
            }
        }
        return conflicts;
    }

    private boolean isDeclaredByClass(ClassInfo c, String name, String desc, Trace trace) {
        ClassInfo current = c;
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++) {
            final MethodInfo method = current.findMethod(name, desc);
            if (method != null && canOverride(method)) {
                return true;
            }
            current = current.getSuperName() == null ? null : world.find(current.getSuperName(), trace);
        }
        return false;
    }

    private Problem defaultMethodConflict(ClassInfo c, List<MethodInfo> conflict, Trace trace) {
        final MethodInfo reported = conflict.stream()
                .filter(method -> world.getTargetNames().contains(method.owner()))
                .findFirst()
                .orElse(conflict.get(0));
        return new Problem(FindingCode.DEFAULT_METHOD_CONFLICT, null, world.find(reported.owner(), trace),
                reported.display(), c.getName() + " inherits conflicting default methods: "
                + conflict.stream().map(MethodInfo::display).collect(Collectors.joining(", ")), RuntimeErrors.ICCE);
    }

    private static String signature(MethodInfo method) {
        return method.name() + method.desc();
    }

    /** @param excluded signatures not to report */
    private List<Problem> unimplementedAbstractMethods(ClassInfo c, Set<String> excluded, Trace trace) {
        final List<Problem> problems = new ArrayList<>();
        final List<ClassInfo> supertypes = new ArrayList<>();
        ClassInfo current = c.getSuperName() == null ? null : world.find(c.getSuperName(), trace);
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++) {
            supertypes.add(current);
            current = current.getSuperName() == null ? null : world.find(current.getSuperName(), trace);
        }
        supertypes.addAll(resolver.superinterfaces(c, trace).interfaces());
        final Set<String> seen = new HashSet<>(excluded);
        for (final ClassInfo supertype : supertypes) {
            for (final MethodInfo abstractMethod : supertype.getMethods()) {
                if (!abstractMethod.isAbstract() || abstractMethod.isStatic()
                        || !seen.add(signature(abstractMethod))) {
                    continue;
                }
                final Resolution selected = resolver.resolveMethod(c.getName(), abstractMethod.name(),
                        abstractMethod.desc(), trace);
                if (selected instanceof Resolved resolved && resolved.member() != null
                        && resolved.member().isAbstract()) {
                    problems.add(new Problem(FindingCode.ABSTRACT_NOT_IMPLEMENTED, null, resolved.declaringClass(),
                            resolved.member().display(),
                            c.getName() + " is concrete but doesn't implement abstract method "
                                    + resolved.member().display(), "java.lang.AbstractMethodError"));
                }
            }
        }
        return problems;
    }

    /**
     * The method that {@code method} of {@code c} overrides (JVMS §5.4.5), searching superclasses then
     * superinterfaces; null if none; {@link Overridden#unknown()} if the search reached a missing class first.
     */
    public Overridden findOverridden(ClassInfo c, MethodInfo method) {
        final Trace trace = world.newTrace();
        ClassInfo current = c;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            final String superName = current.getSuperName();
            if (superName == null) {
                break;
            }
            final ClassInfo superclass = world.find(superName, trace);
            if (superclass == null) {
                return new Overridden(null, null, true);
            }
            final MethodInfo candidate = superclass.findMethod(method.name(), method.desc());
            if (candidate != null && isOverridableFrom(candidate, superclass, c)) {
                return new Overridden(superclass, candidate, false);
            }
            current = superclass;
        }
        final Resolver.Superinterfaces interfaces = resolver.superinterfaces(c, trace);
        for (final ClassInfo itf : interfaces.interfaces()) {
            final MethodInfo candidate = itf.findMethod(method.name(), method.desc());
            if (candidate != null && !candidate.isStatic() && !candidate.isPrivate()) {
                return new Overridden(itf, candidate, false);
            }
        }
        return interfaces.missing() != null ? new Overridden(null, null, true) : null;
    }

    /** Whether a method of a class can override (non-static, non-private, not a constructor or initializer). */
    public static boolean canOverride(MethodInfo method) {
        return !method.isStatic() && !method.isPrivate() && !method.name().startsWith("<");
    }

    private static boolean isOverridableFrom(MethodInfo candidate, ClassInfo declaring, ClassInfo subclass) {
        if (candidate.isStatic() || candidate.isPrivate()) {
            return false;
        }
        if ((candidate.access() & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) != 0) {
            return true;
        }
        return declaring.packageName().equals(subclass.packageName());
    }

    /** Whether any supertype of c (transitively, whether found or not) has one of the given names. */
    public boolean hasSupertypeIn(ClassInfo c, Set<String> names) {
        final List<ClassInfo> pending = new ArrayList<>(List.of(c));
        final Set<String> visited = new LinkedHashSet<>();
        while (!pending.isEmpty()) {
            final ClassInfo current = pending.remove(pending.size() - 1);
            final List<String> supers = new ArrayList<>(current.getInterfaces());
            if (current.getSuperName() != null) {
                supers.add(current.getSuperName());
            }
            for (final String name : supers) {
                if (names.contains(name)) {
                    return true;
                }
                if (visited.add(name) && visited.size() < 10_000) {
                    final ClassInfo info = world.find(name);
                    if (info != null) {
                        pending.add(info);
                    }
                }
            }
        }
        return false;
    }

    public World getWorld() {
        return world;
    }

    /**
     * @param consumerMethod the method of the checked class the problem is about, or null
     * @param declaring      the supertype involved
     */
    public record Problem(FindingCode code, MethodInfo consumerMethod, ClassInfo declaring, String targetMember,
                          String message, String runtimeError) {

        public String key() {
            return code + "|" + (consumerMethod == null ? "" : consumerMethod.name() + consumerMethod.desc())
                    + "|" + targetMember.substring(targetMember.indexOf('.') + 1);
        }
    }

    /** @param unknown the search reached a class that isn't in the world */
    public record Overridden(ClassInfo declaring, MethodInfo method, boolean unknown) {
    }
}
