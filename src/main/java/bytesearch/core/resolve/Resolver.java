package bytesearch.core.resolve;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.FieldInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.resolve.Resolution.Failed;
import bytesearch.core.resolve.Resolution.FailureKind;
import bytesearch.core.resolve.Resolution.Resolved;
import bytesearch.core.resolve.Resolution.Unknown;
import bytesearch.core.world.Trace;
import bytesearch.core.world.World;
import org.objectweb.asm.Opcodes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** JVM resolution (JVMS §5.4.3) over one {@link World}, memoized. Thread-safe. */
public final class Resolver {

    private static final String OBJECT = "java/lang/Object";
    private static final int MAX_DEPTH = 256;

    private final World world;
    private final ConcurrentHashMap<Key, Memo> memo = new ConcurrentHashMap<>();

    public Resolver(World world) {
        this.world = world;
    }

    public Resolution resolveClass(String name, Trace trace) {
        return memoized(new Key(Kind.CLASS, name, null, null), trace, t -> resolveClassUncached(name, t));
    }

    public Resolution resolveField(String owner, String name, String desc, Trace trace) {
        return memoized(new Key(Kind.FIELD, owner, name, desc), trace, t -> resolveFieldUncached(owner, name, desc, t));
    }

    public Resolution resolveMethod(String owner, String name, String desc, Trace trace) {
        return memoized(new Key(Kind.METHOD, owner, name, desc), trace,
                t -> resolveMethodUncached(owner, name, desc, t));
    }

    public Resolution resolveInterfaceMethod(String owner, String name, String desc, Trace trace) {
        return memoized(new Key(Kind.INTERFACE_METHOD, owner, name, desc), trace,
                t -> resolveInterfaceMethodUncached(owner, name, desc, t));
    }

    /** Looks up a class by name without resolving array types; a miss becomes Failed or Unknown. */
    public Resolution lookup(String name, Trace trace) {
        final ClassInfo info = world.find(name, trace);
        return info != null ? new Resolved(info, null) : missing(name);
    }

    private Resolution memoized(Key key, Trace trace, Function<Trace, Resolution> compute) {
        final Memo cached = memo.get(key);
        if (cached != null) {
            if (cached.touched) {
                trace.markTouched();
            }
            return cached.resolution;
        }
        final Trace sub = trace.child();
        final Resolution resolution = compute.apply(sub);
        memo.putIfAbsent(key, new Memo(resolution, sub.touched()));
        if (sub.touched()) {
            trace.markTouched();
        }
        return resolution;
    }

    private Resolution missing(String name) {
        return world.isDefinitelyMissing(name) ? new Failed(FailureKind.MISSING_CLASS, name) : new Unknown(name);
    }

    private Resolution resolveClassUncached(String name, Trace trace) {
        if (name.startsWith("[")) {
            int start = 0;
            while (name.charAt(start) == '[') {
                start++;
            }
            if (name.charAt(start) != 'L') {
                return new Resolved(null, null);
            }
            return resolveClass(name.substring(start + 1, name.length() - 1), trace);
        }
        return lookup(name, trace);
    }

    private Resolution resolveFieldUncached(String owner, String name, String desc, Trace trace) {
        final Resolution classResult = resolveClass(owner, trace);
        if (!(classResult instanceof Resolved resolved) || resolved.declaringClass() == null) {
            return classResult instanceof Resolved ? new Failed(FailureKind.MISSING_FIELD, owner + "." + name) : classResult;
        }
        final Resolution found = fieldLookup(resolved.declaringClass(), name, desc, trace, new HashSet<>(), 0);
        return found != null ? found : new Failed(FailureKind.MISSING_FIELD, owner + "." + name + " " + desc);
    }

    /** JVMS §5.4.3.2: the class, then its superinterfaces recursively, then its superclass. Null if not found. */
    private Resolution fieldLookup(ClassInfo c, String name, String desc, Trace trace, Set<String> visited, int depth) {
        if (!visited.add(c.getName()) || depth > MAX_DEPTH) {
            return null;
        }
        final FieldInfo field = c.findField(name, desc);
        if (field != null) {
            return new Resolved(c, field);
        }
        for (final String itf : c.getInterfaces()) {
            final ClassInfo itfInfo = world.find(itf, trace);
            if (itfInfo == null) {
                return missing(itf);
            }
            final Resolution found = fieldLookup(itfInfo, name, desc, trace, visited, depth + 1);
            if (found != null) {
                return found;
            }
        }
        if (c.getSuperName() != null) {
            final ClassInfo superInfo = world.find(c.getSuperName(), trace);
            if (superInfo == null) {
                return missing(c.getSuperName());
            }
            return fieldLookup(superInfo, name, desc, trace, visited, depth + 1);
        }
        return null;
    }

    /**
     * Whether a lookup of the field from {@code owner} would reach it if it didn't stop at the first match.
     * Supertypes that aren't in the world are skipped.
     */
    public boolean isOnFieldLookupPath(String owner, FieldInfo field) {
        final Deque<String> pending = new ArrayDeque<>(List.of(owner));
        final Set<String> visited = new HashSet<>();
        while (!pending.isEmpty()) {
            final String name = pending.remove();
            final ClassInfo info = visited.add(name) ? world.find(name) : null;
            if (info == null) {
                continue;
            }
            if (name.equals(field.owner())) {
                return info.findField(field.name(), field.desc()) != null;
            }
            pending.addAll(info.getInterfaces());
            if (info.getSuperName() != null) {
                pending.add(info.getSuperName());
            }
        }
        return false;
    }

    private Resolution resolveMethodUncached(String owner, String name, String desc, Trace trace) {
        final Resolution classResult = resolveClass(owner, trace);
        if (!(classResult instanceof Resolved resolved)) {
            return classResult;
        }
        ClassInfo c = resolved.declaringClass();
        if (c == null || owner.startsWith("[")) {
            c = world.find(OBJECT, trace);
            if (c == null) {
                return missing(OBJECT);
            }
        }
        if (c.isInterface()) {
            return new Failed(FailureKind.CLASS_EXPECTED, owner);
        }
        final MethodInfo polymorphic = signaturePolymorphic(c, name);
        if (polymorphic != null) {
            return new Resolved(c, polymorphic);
        }
        if (name.equals("<init>")) {
            // Resolution would find a superclass constructor, but invokespecial/REF_newInvokeSpecial then throw
            // NoSuchMethodError unless it's declared in the referenced class itself (JVMS §6.5 invokespecial).
            final MethodInfo constructor = c.findMethod(name, desc);
            return constructor != null
                    ? new Resolved(c, constructor)
                    : new Failed(FailureKind.MISSING_METHOD, owner + "." + name + " " + desc);
        }
        ClassInfo current = c;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            final MethodInfo method = current.findMethod(name, desc);
            if (method != null) {
                return new Resolved(current, method);
            }
            final String superName = current.getSuperName();
            if (superName == null) {
                break;
            }
            final ClassInfo superInfo = world.find(superName, trace);
            if (superInfo == null) {
                return missing(superName);
            }
            current = superInfo;
        }
        final Resolution fromInterfaces = maximallySpecific(c, name, desc, trace);
        return fromInterfaces != null
                ? fromInterfaces
                : new Failed(FailureKind.MISSING_METHOD, owner + "." + name + " " + desc);
    }

    private Resolution resolveInterfaceMethodUncached(String owner, String name, String desc, Trace trace) {
        final Resolution classResult = resolveClass(owner, trace);
        if (!(classResult instanceof Resolved resolved)) {
            return classResult;
        }
        final ClassInfo c = resolved.declaringClass();
        if (c == null || !c.isInterface()) {
            return new Failed(FailureKind.INTERFACE_EXPECTED, owner);
        }
        final MethodInfo declared = c.findMethod(name, desc);
        if (declared != null) {
            return new Resolved(c, declared);
        }
        final ClassInfo object = world.find(OBJECT, trace);
        if (object == null) {
            return missing(OBJECT);
        }
        final MethodInfo objectMethod = object.findMethod(name, desc);
        if (objectMethod != null && objectMethod.isPublic() && !objectMethod.isStatic()) {
            return new Resolved(object, objectMethod);
        }
        final Resolution fromInterfaces = maximallySpecific(c, name, desc, trace);
        return fromInterfaces != null
                ? fromInterfaces
                : new Failed(FailureKind.MISSING_METHOD, owner + "." + name + " " + desc);
    }

    /**
     * JVMS §5.4.3.3 step 3 / §5.4.3.4 step 4: a unique non-abstract maximally-specific superinterface method, else
     * any non-private non-static superinterface method. Null if there's none and no superinterface was missing.
     */
    private Resolution maximallySpecific(ClassInfo c, String name, String desc, Trace trace) {
        final Set<ClassInfo> superinterfaces = new LinkedHashSet<>();
        final String missing = collectSuperinterfaces(c, superinterfaces, trace, new HashSet<>(), 0);
        final List<ClassInfo> candidates = new ArrayList<>();
        for (final ClassInfo itf : superinterfaces) {
            final MethodInfo method = itf.findMethod(name, desc);
            if (method != null && !method.isPrivate() && !method.isStatic()) {
                candidates.add(itf);
            }
        }
        if (candidates.isEmpty()) {
            return missing != null ? missing(missing) : null;
        }
        final List<ClassInfo> nonAbstract = withoutShadowed(candidates, trace).stream()
                .filter(itf -> !itf.findMethod(name, desc).isAbstract())
                .toList();
        final ClassInfo chosen = nonAbstract.size() == 1 ? nonAbstract.get(0) : candidates.get(0);
        return new Resolved(chosen, chosen.findMethod(name, desc));
    }

    /** The interfaces that have no subinterface among the others: those whose methods are maximally specific. */
    List<ClassInfo> withoutShadowed(List<ClassInfo> candidates, Trace trace) {
        final List<ClassInfo> maximal = new ArrayList<>();
        for (final ClassInfo candidate : candidates) {
            boolean shadowed = false;
            for (final ClassInfo other : candidates) {
                if (other != candidate && isSubinterface(other, candidate, trace)) {
                    shadowed = true;
                    break;
                }
            }
            if (!shadowed) {
                maximal.add(candidate);
            }
        }
        return maximal;
    }

    /** Adds every superinterface of c and its superclasses; returns the first missing class name, if any. */
    private String collectSuperinterfaces(ClassInfo c, Set<ClassInfo> out, Trace trace, Set<String> visited, int depth) {
        if (!visited.add(c.getName()) || depth > MAX_DEPTH) {
            return null;
        }
        String missing = null;
        for (final String itf : c.getInterfaces()) {
            final ClassInfo itfInfo = world.find(itf, trace);
            if (itfInfo == null) {
                missing = missing != null ? missing : itf;
                continue;
            }
            out.add(itfInfo);
            final String nested = collectSuperinterfaces(itfInfo, out, trace, visited, depth + 1);
            missing = missing != null ? missing : nested;
        }
        if (c.getSuperName() != null && !c.isInterface()) {
            final ClassInfo superInfo = world.find(c.getSuperName(), trace);
            if (superInfo == null) {
                missing = missing != null ? missing : c.getSuperName();
            } else {
                final String nested = collectSuperinterfaces(superInfo, out, trace, visited, depth + 1);
                missing = missing != null ? missing : nested;
            }
        }
        return missing;
    }

    /** Whether sub is a (transitive) subinterface of sup, sub != sup. */
    public boolean isSubinterface(ClassInfo sub, ClassInfo sup, Trace trace) {
        final Set<ClassInfo> supers = new LinkedHashSet<>();
        collectSuperinterfaces(sub, supers, trace, new HashSet<>(), 0);
        for (final ClassInfo info : supers) {
            if (info.getName().equals(sup.getName())) {
                return true;
            }
        }
        return false;
    }

    /** Every superinterface of c (transitively, including those of its superclasses), plus the first missing one. */
    public Superinterfaces superinterfaces(ClassInfo c, Trace trace) {
        final Set<ClassInfo> result = new LinkedHashSet<>();
        final String missing = collectSuperinterfaces(c, result, trace, new HashSet<>(), 0);
        return new Superinterfaces(List.copyOf(result), missing);
    }

    /**
     * Whether sub is sup or a subclass of it, walking sub's superclass chain.
     *
     * @return null if the chain reached a class that isn't in the world before deciding
     */
    public Boolean isSubclassOrSame(ClassInfo sub, String sup, Trace trace) {
        ClassInfo current = sub;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            if (current.getName().equals(sup)) {
                return true;
            }
            final String superName = current.getSuperName();
            if (superName == null) {
                return false;
            }
            current = world.find(superName, trace);
            if (current == null) {
                return null;
            }
        }
        return false;
    }

    /** JVMS §2.9.3: native varargs methods of MethodHandle/VarHandle taking a single Object[]. */
    private static MethodInfo signaturePolymorphic(ClassInfo c, String name) {
        if (!c.getName().equals("java/lang/invoke/MethodHandle") && !c.getName().equals("java/lang/invoke/VarHandle")) {
            return null;
        }
        MethodInfo found = null;
        for (final MethodInfo method : c.getMethods()) {
            if (method.name().equals(name)) {
                if (found != null) {
                    return null;
                }
                found = method;
            }
        }
        final int required = Opcodes.ACC_NATIVE | Opcodes.ACC_VARARGS;
        if (found != null && (found.access() & required) == required
                && found.desc().startsWith("([Ljava/lang/Object;)")) {
            return found;
        }
        return null;
    }

    public World getWorld() {
        return world;
    }

    public record Superinterfaces(List<ClassInfo> interfaces, String missing) {
    }

    private enum Kind {
        CLASS,
        FIELD,
        METHOD,
        INTERFACE_METHOD
    }

    private record Key(Kind kind, String owner, String name, String desc) {
    }

    private record Memo(Resolution resolution, boolean touched) {
    }
}
