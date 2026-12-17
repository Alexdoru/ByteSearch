package bytesearch.core.model;

/**
 * One reference, decoded on demand from a {@link RefTable}.
 *
 * @param opcode the instruction opcode, or the handle tag for {@link ReferenceKind#METHOD_HANDLE}
 * @param lambdaSite whether it was found in a LambdaMetafactory call site
 * @param fromMethod null for class-level references (superclass, interfaces)
 */
public record Reference(ReferenceKind kind, String owner, String name, String desc, int opcode, boolean itf, Via via,
                        RefRole role, boolean lambdaSite, int line, ClassInfo fromClass, MethodInfo fromMethod) {

    public String targetDisplay() {
        if (kind == ReferenceKind.REFLECTION) {
            return ReflectionFact.of(this).targetDisplay();
        }
        if (kind == ReferenceKind.TYPE || kind == ReferenceKind.STRING_CONSTANT) {
            return owner;
        }
        return owner + "." + name + " " + desc;
    }
}
