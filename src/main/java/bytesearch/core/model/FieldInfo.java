package bytesearch.core.model;

import java.util.List;

public record FieldInfo(String owner, String name, String desc, int access, List<AnnotationInfo> annotations)
        implements MemberInfo {
}
