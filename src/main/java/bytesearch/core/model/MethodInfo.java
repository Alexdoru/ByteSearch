package bytesearch.core.model;

import java.util.List;

/**
 * @param parameterAnnotations the annotations of each parameter, by the class file's (annotable) parameter index;
 *                             empty when no parameter is annotated
 * @param annotationDefault    the default value of an annotation interface element (see {@link AnnotationInfo} for
 *                             the value types), or null if there is none
 * @param refs                 the method's references packed by {@link RefTable}, indexing into the owning artifact's
 *                             string pool
 */
public record MethodInfo(String owner, String name, String desc, int access, List<AnnotationInfo> annotations,
                         List<List<AnnotationInfo>> parameterAnnotations, Object annotationDefault, int[] refs)
        implements MemberInfo {
}
