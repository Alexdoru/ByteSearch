package bytesearch.core.model;

public final class Descriptors {

    private Descriptors() {
    }

    /**
     * The class an internal name or array descriptor (as used by type instructions and member owners) refers to:
     * the element class for arrays, null for primitive arrays.
     */
    public static String elementClass(String internalNameOrArray) {
        if (internalNameOrArray.isEmpty() || internalNameOrArray.charAt(0) != '[') {
            return internalNameOrArray;
        }
        return descriptorClass(internalNameOrArray);
    }

    /** The class a field descriptor refers to (the element class for arrays), or null for primitives. */
    public static String descriptorClass(String descriptor) {
        int start = 0;
        while (start < descriptor.length() && descriptor.charAt(start) == '[') {
            start++;
        }
        if (start < descriptor.length() && descriptor.charAt(start) == 'L') {
            return descriptor.substring(start + 1, descriptor.length() - 1);
        }
        return null;
    }
}
