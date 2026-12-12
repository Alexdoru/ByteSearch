package bytesearch.core.model;

/**
 * Where a reference came from inside its instruction or class, beyond its {@link Via}.
 */
public enum RefRole {
    NONE,
    /** The bootstrap method handle of an invokedynamic or ConstantDynamic. */
    BOOTSTRAP,
    /** Something found in the static bootstrap arguments. */
    BSM_ARG,
    /** A class in the invokedynamic call site descriptor. */
    CALLSITE_TYPE,
    /** The functional interface method a LambdaMetafactory call site implements. */
    LAMBDA_SAM,
    /** An extra bridge method type of an altMetafactory call site; directly follows its LAMBDA_SAM. */
    LAMBDA_BRIDGE,
    /** An extra marker interface of an altMetafactory call site; directly follows its LAMBDA_SAM. */
    LAMBDA_MARKER,
    SUPERCLASS,
    INTERFACE
}
