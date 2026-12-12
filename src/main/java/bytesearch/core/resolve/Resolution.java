package bytesearch.core.resolve;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MemberInfo;

/** Tri-state result of resolving a symbolic reference (SPEC §A3.5). */
public sealed interface Resolution {

    /**
     * @param declaringClass the class declaring the member (or the class itself for class resolution);
     *                       null for primitive array types, which always resolve
     * @param member         null for class resolution
     */
    record Resolved(ClassInfo declaringClass, MemberInfo member) implements Resolution {
    }

    /** Definitively broken: every class on the lookup path was known. */
    record Failed(FailureKind kind, String subject) implements Resolution {
    }

    /** The lookup reached a class that isn't in the world. */
    record Unknown(String missingClass) implements Resolution {
    }

    enum FailureKind {
        MISSING_CLASS,
        MISSING_METHOD,
        MISSING_FIELD,
        /** A Methodref whose class is an interface. */
        CLASS_EXPECTED,
        /** An InterfaceMethodref whose class is not an interface. */
        INTERFACE_EXPECTED
    }
}
