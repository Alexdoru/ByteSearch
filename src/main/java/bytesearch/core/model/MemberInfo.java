package bytesearch.core.model;

import org.objectweb.asm.Opcodes;

public interface MemberInfo {

    String owner();

    String name();

    String desc();

    int access();

    default boolean isStatic() {
        return (access() & Opcodes.ACC_STATIC) != 0;
    }

    default boolean isPublic() {
        return (access() & Opcodes.ACC_PUBLIC) != 0;
    }

    default boolean isPrivate() {
        return (access() & Opcodes.ACC_PRIVATE) != 0;
    }

    default boolean isProtected() {
        return (access() & Opcodes.ACC_PROTECTED) != 0;
    }

    default boolean isFinal() {
        return (access() & Opcodes.ACC_FINAL) != 0;
    }

    default boolean isAbstract() {
        return (access() & Opcodes.ACC_ABSTRACT) != 0;
    }

    default String display() {
        return owner() + "." + name() + " " + desc();
    }
}
