package bytesearch.analysis;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.FieldInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.model.ReflectionFact;
import bytesearch.core.model.ReflectionLookup;
import bytesearch.core.world.World;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/** Whether the member a reflective lookup looks for exists (SPEC §A4.6). */
final class ReflectionLookups {

    private ReflectionLookups() {
    }

    enum Presence {
        FOUND,
        MISSING,
        /** Not found, but a supertype that could declare it isn't available. */
        UNKNOWN
    }

    /** @param owner the class the fact looks in, as found in the world */
    static Presence member(World world, ClassInfo owner, ReflectionFact fact) {
        final ReflectionLookup lookup = fact.lookup();
        if (lookup == ReflectionLookup.DECLARED_FIELD || lookup == ReflectionLookup.DECLARED_METHOD
                || lookup == ReflectionLookup.CONSTRUCTOR) {
            return declares(owner, fact) ? Presence.FOUND : Presence.MISSING;
        }
        boolean unknown = false;
        final Deque<ClassInfo> pending = new ArrayDeque<>();
        final Set<String> seen = new HashSet<>();
        pending.add(owner);
        seen.add(owner.getName());
        while (!pending.isEmpty()) {
            final ClassInfo current = pending.poll();
            if (declares(current, fact)) {
                return Presence.FOUND;
            }
            final Set<String> supertypes = new HashSet<>(current.getInterfaces());
            if (current.getSuperName() != null) {
                supertypes.add(current.getSuperName());
            }
            for (final String supertype : supertypes) {
                if (seen.add(supertype)) {
                    final ClassInfo info = world.find(supertype);
                    if (info == null) {
                        unknown = true;
                    } else {
                        pending.add(info);
                    }
                }
            }
        }
        return unknown ? Presence.UNKNOWN : Presence.MISSING;
    }

    private static boolean declares(ClassInfo info, ReflectionFact fact) {
        final String desc = fact.memberDesc();
        if (fact.lookup().isField()) {
            for (final FieldInfo field : info.getFields()) {
                if (fact.names().contains(field.name()) && (desc == null || desc.equals(field.desc()))) {
                    return true;
                }
            }
            return false;
        }
        final boolean constructor = fact.lookup() == ReflectionLookup.CONSTRUCTOR;
        for (final MethodInfo method : info.getMethods()) {
            final boolean nameMatches = constructor ? method.name().equals("<init>")
                    : fact.names().contains(method.name());
            if (nameMatches && (desc == null || (desc.endsWith(")") ? method.desc().startsWith(desc)
                    : method.desc().equals(desc)))) {
                return true;
            }
        }
        return false;
    }
}
