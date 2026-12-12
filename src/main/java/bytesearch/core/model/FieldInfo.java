package bytesearch.core.model;

public record FieldInfo(String owner, String name, String desc, int access) implements MemberInfo {
}
