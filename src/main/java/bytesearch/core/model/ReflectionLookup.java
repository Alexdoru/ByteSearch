package bytesearch.core.model;

/** What a reflective lookup looks for (SPEC §A4.6). Stored in the opcode slot of a REFLECTION reference. */
public enum ReflectionLookup {
    CLASS,
    /** A field of the class or one of its supertypes. */
    FIELD,
    /** A field declared by the class itself. */
    DECLARED_FIELD,
    /** A method of the class or one of its supertypes. */
    METHOD,
    /** A method declared by the class itself. */
    DECLARED_METHOD,
    CONSTRUCTOR;

    public boolean isField() {
        return this == FIELD || this == DECLARED_FIELD;
    }

    public boolean isMethod() {
        return this == METHOD || this == DECLARED_METHOD || this == CONSTRUCTOR;
    }
}
