package bytesearch.core.resolve;

final class RuntimeErrors {

    static final String NO_CLASS_DEF = "java.lang.NoClassDefFoundError";
    static final String NO_SUCH_METHOD = "java.lang.NoSuchMethodError";
    static final String NO_SUCH_FIELD = "java.lang.NoSuchFieldError";
    static final String ICCE = "java.lang.IncompatibleClassChangeError";
    static final String ILLEGAL_ACCESS = "java.lang.IllegalAccessError";
    static final String INSTANTIATION = "java.lang.InstantiationError";
    static final String ABSTRACT_METHOD = "java.lang.AbstractMethodError";
    static final String BOOTSTRAP_METHOD = "java.lang.BootstrapMethodError";

    private RuntimeErrors() {
    }
}
