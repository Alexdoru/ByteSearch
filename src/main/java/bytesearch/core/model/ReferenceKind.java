package bytesearch.core.model;

public enum ReferenceKind {
    METHOD_CALL,
    FIELD_ACCESS,
    TYPE,
    METHOD_HANDLE,
    STRING_CONSTANT,
    /** A reflective lookup, see {@link ReflectionFact}. */
    REFLECTION
}
