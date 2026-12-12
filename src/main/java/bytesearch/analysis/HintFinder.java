package bytesearch.analysis;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MemberInfo;
import bytesearch.core.model.Reference;
import bytesearch.core.resolve.Outcome;
import bytesearch.core.world.World;
import bytesearch.report.FindingCode;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** "Did you mean" hints for findings, looked up in the NEW world (SPEC §A4.9). */
final class HintFinder {

    private static final int MAX_SUPERCLASSES = 32;

    private final World world;

    HintFinder(World world) {
        this.world = world;
    }

    String hint(Reference ref, Outcome outcome) {
        return switch (outcome.code()) {
            case MISSING_METHOD, MISSING_FIELD -> missingMemberHint(ref, outcome.code() == FindingCode.MISSING_FIELD);
            case STATIC_MISMATCH, ILLEGAL_ACCESS -> movedMemberHint(ref, outcome);
            default -> null;
        };
    }

    private String missingMemberHint(Reference ref, boolean field) {
        final List<MemberInfo> members = membersInHierarchy(ref.owner(), field);
        final List<String> otherDescs = new ArrayList<>();
        for (final MemberInfo member : members) {
            if (member.name().equals(ref.name()) && !member.desc().equals(ref.desc())) {
                otherDescs.add(member.desc() + (member.owner().equals(ref.owner()) ? "" : " in " + member.owner()));
            }
        }
        if (!otherDescs.isEmpty()) {
            return (field ? "type" : "descriptor") + " changed from " + ref.desc() + " to "
                    + String.join(" or ", otherDescs);
        }
        for (final MemberInfo member : members) {
            if (member.desc().equals(ref.desc()) && isSimilarName(member.name(), ref.name())) {
                return "renamed to " + member.name() + "?"
                        + (member.owner().equals(ref.owner()) ? "" : " (in " + member.owner() + ")");
            }
        }
        return null;
    }

    private static String movedMemberHint(Reference ref, Outcome outcome) {
        final ClassInfo declaring = outcome.resolvedClass();
        final MemberInfo member = outcome.resolvedMember();
        if (declaring == null || member == null || declaring.getName().equals(ref.owner())) {
            return null;
        }
        return "now resolves to " + member.display() + " declared in " + declaring.getName()
                + " (" + describeAccess(member) + ")";
    }

    private List<MemberInfo> membersInHierarchy(String owner, boolean field) {
        final List<MemberInfo> result = new ArrayList<>();
        if (owner.startsWith("[")) {
            return result;
        }
        ClassInfo current = world.find(owner);
        for (int i = 0; current != null && i < MAX_SUPERCLASSES; i++) {
            result.addAll(field ? current.getFields() : current.getMethods());
            if (field || i == 0) {
                for (final String itf : current.getInterfaces()) {
                    final ClassInfo itfInfo = world.find(itf);
                    if (itfInfo != null) {
                        result.addAll(field ? itfInfo.getFields() : itfInfo.getMethods());
                    }
                }
            }
            current = current.getSuperName() == null ? null : world.find(current.getSuperName());
        }
        return result;
    }

    private static boolean isSimilarName(String a, String b) {
        if (a.equalsIgnoreCase(b)) {
            return true;
        }
        final String la = a.toLowerCase(Locale.ROOT);
        final String lb = b.toLowerCase(Locale.ROOT);
        if (Math.min(la.length(), lb.length()) >= 3 && (la.startsWith(lb) || lb.startsWith(la))) {
            return true;
        }
        return levenshtein(la, lb) <= Math.max(1, Math.min(la.length(), lb.length()) / 4);
    }

    private static int levenshtein(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                final int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            final int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    private static String describeAccess(MemberInfo member) {
        final List<String> parts = new ArrayList<>();
        if ((member.access() & Opcodes.ACC_PUBLIC) != 0) {
            parts.add("public");
        } else if ((member.access() & Opcodes.ACC_PROTECTED) != 0) {
            parts.add("protected");
        } else if ((member.access() & Opcodes.ACC_PRIVATE) != 0) {
            parts.add("private");
        } else {
            parts.add("package-private");
        }
        if (member.isStatic()) {
            parts.add("static");
        }
        return String.join(" ", parts);
    }
}
