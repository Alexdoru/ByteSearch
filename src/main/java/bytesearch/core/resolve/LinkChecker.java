package bytesearch.core.resolve;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MemberInfo;
import bytesearch.core.model.RefRole;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.model.Via;
import bytesearch.core.resolve.Resolution.Resolved;
import bytesearch.core.world.Trace;
import bytesearch.report.FindingCode;
import org.objectweb.asm.Opcodes;

/** The link-time checks of SPEC §A3.5 that run once a reference has resolved. */
public final class LinkChecker {

    /** Class files from Java 11 on use NestHost/NestMembers for private access between nestmates. */
    private static final int NESTMATES_MIN_VERSION = 55;

    private final Resolver resolver;

    public LinkChecker(Resolver resolver) {
        this.resolver = resolver;
    }

    /** @return null if every check passes */
    public Outcome checkType(Reference ref, ClassInfo accessor, Resolved resolved) {
        final ClassInfo c = resolved.declaringClass();
        if (c == null) {
            return null;
        }
        if (!isClassAccessible(c, accessor)) {
            return Outcome.violation(FindingCode.ILLEGAL_ACCESS, RuntimeErrors.ILLEGAL_ACCESS,
                    "Class " + c.getName() + " is not public and " + accessor.getName()
                            + " is in another package", c, null);
        }
        if (ref.opcode() == Opcodes.NEW && ref.via() == Via.DIRECT
                && (c.isAbstract() || c.isInterface())) {
            return Outcome.violation(FindingCode.ABSTRACT_INSTANTIATION, RuntimeErrors.INSTANTIATION,
                    "Class " + c.getName() + " is " + (c.isInterface() ? "an interface" : "abstract")
                            + " but is instantiated with new", c, null);
        }
        if (ref.role() == RefRole.SUPERCLASS && c.isInterface()) {
            return Outcome.violation(FindingCode.CLASS_INTERFACE_MISMATCH, RuntimeErrors.ICCE,
                    "Superclass " + c.getName() + " is an interface", c, null);
        }
        if (ref.role() == RefRole.INTERFACE && !c.isInterface()) {
            return Outcome.violation(FindingCode.CLASS_INTERFACE_MISMATCH, RuntimeErrors.ICCE,
                    "Implemented interface " + c.getName() + " is a class", c, null);
        }
        return null;
    }

    /** @return null if every check passes */
    public Outcome checkMember(Reference ref, ClassInfo accessor, Resolved resolved, Trace trace) {
        if (ref.owner().startsWith("[") || resolved.member() == null) {
            return null;
        }
        final ClassInfo declaring = resolved.declaringClass();
        final MemberInfo member = resolved.member();
        final ClassInfo symbolic = resolver.getWorld().find(ref.owner(), trace);
        if (symbolic != null && !isClassAccessible(symbolic, accessor)) {
            return Outcome.violation(FindingCode.ILLEGAL_ACCESS, RuntimeErrors.ILLEGAL_ACCESS,
                    "Class " + symbolic.getName() + " is not public and " + accessor.getName()
                            + " is in another package", declaring, member);
        }
        final boolean expectStatic = expectsStatic(ref);
        if (member.isStatic() != expectStatic && !isSignaturePolymorphicCall(declaring)) {
            return Outcome.violation(FindingCode.STATIC_MISMATCH, RuntimeErrors.ICCE,
                    kindName(ref) + " " + member.display() + " is " + (member.isStatic() ? "static" : "not static")
                            + " but is accessed as " + (expectStatic ? "static" : "an instance member"),
                    declaring, member);
        }
        final String accessProblem = memberAccessProblem(ref, accessor, declaring, symbolic, member, trace);
        if (accessProblem != null) {
            return Outcome.violation(FindingCode.ILLEGAL_ACCESS, RuntimeErrors.ILLEGAL_ACCESS,
                    kindName(ref) + " " + member.display() + " is " + accessProblem, declaring, member);
        }
        if (isWrite(ref) && member.isFinal() && !declaring.getName().equals(accessor.getName())) {
            return Outcome.violation(FindingCode.FINAL_FIELD_WRITE, RuntimeErrors.ILLEGAL_ACCESS,
                    "Field " + member.display() + " is final but is written from " + accessor.getName(),
                    declaring, member);
        }
        return null;
    }

    private static boolean isSignaturePolymorphicCall(ClassInfo declaring) {
        return declaring.getName().equals("java/lang/invoke/MethodHandle")
                || declaring.getName().equals("java/lang/invoke/VarHandle");
    }

    /** JVMS §5.4.4, with the runtime package approximated by the package name. Null if accessible. */
    private String memberAccessProblem(Reference ref, ClassInfo accessor, ClassInfo declaring, ClassInfo symbolic,
                                       MemberInfo member, Trace trace) {
        if (member.isPublic()) {
            return null;
        }
        if (member.isPrivate()) {
            if (declaring.getName().equals(accessor.getName()) || areNestmates(declaring, accessor)) {
                return null;
            }
            return "private and not accessible from " + accessor.getName();
        }
        final boolean samePackage = declaring.packageName().equals(accessor.packageName());
        if (samePackage) {
            return null;
        }
        if (!member.isProtected()) {
            return "package-private and " + accessor.getName() + " is in another package";
        }
        final Boolean subclass = resolver.isSubclassOrSame(accessor, declaring.getName(), trace);
        if (subclass == null) {
            return null;
        }
        if (!subclass) {
            return "protected and " + accessor.getName() + " is neither in its package nor a subclass";
        }
        if (!member.isStatic() && !member.name().equals("<init>") && symbolic != null
                && !isRelated(symbolic, accessor, trace)) {
            return "protected and accessed through " + symbolic.getName() + ", which is not "
                    + accessor.getName() + " or one of its subclasses or superclasses";
        }
        return null;
    }

    private boolean isRelated(ClassInfo symbolic, ClassInfo accessor, Trace trace) {
        final Boolean down = resolver.isSubclassOrSame(symbolic, accessor.getName(), trace);
        final Boolean up = resolver.isSubclassOrSame(accessor, symbolic.getName(), trace);
        return down == null || up == null || down || up;
    }

    private static boolean areNestmates(ClassInfo a, ClassInfo b) {
        return a.getMajorVersion() >= NESTMATES_MIN_VERSION && b.getMajorVersion() >= NESTMATES_MIN_VERSION
                && a.effectiveNestHost().equals(b.effectiveNestHost());
    }

    static boolean isClassAccessible(ClassInfo c, ClassInfo accessor) {
        return c.isPublic() || c.packageName().equals(accessor.packageName());
    }

    static boolean expectsStatic(Reference ref) {
        final int op = ref.opcode();
        if (ref.kind() == ReferenceKind.METHOD_HANDLE) {
            return op == Opcodes.H_GETSTATIC || op == Opcodes.H_PUTSTATIC || op == Opcodes.H_INVOKESTATIC;
        }
        return op == Opcodes.INVOKESTATIC || op == Opcodes.GETSTATIC || op == Opcodes.PUTSTATIC;
    }

    private static boolean isWrite(Reference ref) {
        final int op = ref.opcode();
        if (ref.kind() == ReferenceKind.METHOD_HANDLE) {
            return op == Opcodes.H_PUTFIELD || op == Opcodes.H_PUTSTATIC;
        }
        return ref.kind() == ReferenceKind.FIELD_ACCESS && (op == Opcodes.PUTFIELD || op == Opcodes.PUTSTATIC);
    }

    static boolean isFieldRef(Reference ref) {
        if (ref.kind() == ReferenceKind.FIELD_ACCESS) {
            return true;
        }
        final int op = ref.opcode();
        return ref.kind() == ReferenceKind.METHOD_HANDLE && op >= Opcodes.H_GETFIELD && op <= Opcodes.H_PUTSTATIC;
    }

    private static String kindName(Reference ref) {
        if (isFieldRef(ref)) {
            return "Field";
        }
        return "<init>".equals(ref.name()) ? "Constructor" : "Method";
    }
}
