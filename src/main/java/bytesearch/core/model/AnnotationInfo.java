package bytesearch.core.model;

import java.util.Map;

/**
 * An annotation with its element values. Values are String, boxed primitives, {@link TypeValue},
 * {@link EnumValue}, nested {@link AnnotationInfo}, or a List of those.
 */
public record AnnotationInfo(String desc, boolean visible, Map<String, Object> values) {

    public record TypeValue(String desc) {
    }

    public record EnumValue(String desc, String value) {
    }
}
