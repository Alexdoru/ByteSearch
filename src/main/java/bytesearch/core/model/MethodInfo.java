package bytesearch.core.model;

import java.util.List;

/**
 * @param refs the method's references packed by {@link RefTable}, indexing into the owning artifact's string pool
 */
public record MethodInfo(String owner, String name, String desc, int access, List<AnnotationInfo> annotations, int[] refs)
        implements MemberInfo {
}
