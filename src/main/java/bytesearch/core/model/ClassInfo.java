package bytesearch.core.model;

import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.List;

public final class ClassInfo {

    private final Artifact artifact;
    private final String name;
    private final int access;
    private final int majorVersion;
    private final String superName;
    private final List<String> interfaces;
    private final String sourceFile;
    private final String nestHost;
    private final List<String> nestMembers;
    private final List<FieldInfo> fields;
    private final List<MethodInfo> methods;
    private final List<AnnotationInfo> annotations;

    public ClassInfo(Artifact artifact, String name, int access, int majorVersion, String superName,
                     List<String> interfaces, String sourceFile, String nestHost, List<String> nestMembers,
                     List<FieldInfo> fields, List<MethodInfo> methods, List<AnnotationInfo> annotations) {
        this.artifact = artifact;
        this.name = name;
        this.access = access;
        this.majorVersion = majorVersion;
        this.superName = superName;
        this.interfaces = List.copyOf(interfaces);
        this.sourceFile = sourceFile;
        this.nestHost = nestHost;
        this.nestMembers = List.copyOf(nestMembers);
        this.fields = List.copyOf(fields);
        this.methods = List.copyOf(methods);
        this.annotations = List.copyOf(annotations);
    }

    public boolean isInterface() {
        return (access & Opcodes.ACC_INTERFACE) != 0;
    }

    public boolean isAbstract() {
        return (access & Opcodes.ACC_ABSTRACT) != 0;
    }

    public boolean isPublic() {
        return (access & Opcodes.ACC_PUBLIC) != 0;
    }

    public boolean isFinal() {
        return (access & Opcodes.ACC_FINAL) != 0;
    }

    public String packageName() {
        final int slash = name.lastIndexOf('/');
        return slash < 0 ? "" : name.substring(0, slash);
    }

    /** The nest host as defined by JVMS §5.4.4: the NestHost attribute, or the class itself. */
    public String effectiveNestHost() {
        return nestHost != null ? nestHost : name;
    }

    public FieldInfo findField(String fieldName, String fieldDesc) {
        for (final FieldInfo field : fields) {
            if (field.name().equals(fieldName) && field.desc().equals(fieldDesc)) {
                return field;
            }
        }
        return null;
    }

    public MethodInfo findMethod(String methodName, String methodDesc) {
        for (final MethodInfo method : methods) {
            if (method.name().equals(methodName) && method.desc().equals(methodDesc)) {
                return method;
            }
        }
        return null;
    }

    /**
     * All references of this class: the class-level superclass/interface references first, then each method's
     * references in instruction order.
     */
    public List<Reference> references() {
        final List<Reference> result = new ArrayList<>();
        if (superName != null) {
            result.add(classLevelRef(superName, RefRole.SUPERCLASS));
        }
        for (final String itf : interfaces) {
            result.add(classLevelRef(itf, RefRole.INTERFACE));
        }
        final String[] pool = artifact.getPool();
        for (final MethodInfo method : methods) {
            final int[] refs = method.refs();
            final int count = RefTable.count(refs);
            for (int i = 0; i < count; i++) {
                result.add(RefTable.decode(refs, i, pool, this, method));
            }
        }
        return result;
    }

    /** The references of one method of this class, in instruction order. */
    public List<Reference> references(MethodInfo method) {
        final int[] refs = method.refs();
        final int count = RefTable.count(refs);
        final List<Reference> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            result.add(RefTable.decode(refs, i, artifact.getPool(), this, method));
        }
        return result;
    }

    private Reference classLevelRef(String target, RefRole role) {
        return new Reference(ReferenceKind.TYPE, target, null, null, 0, false, Via.DIRECT, role, false, 0, this, null);
    }

    @Override
    public String toString() {
        return name + " (" + artifact.getOrigin() + ")";
    }

    public Artifact getArtifact() {
        return artifact;
    }

    public String getName() {
        return name;
    }

    public int getAccess() {
        return access;
    }

    public int getMajorVersion() {
        return majorVersion;
    }

    public String getSuperName() {
        return superName;
    }

    public List<String> getInterfaces() {
        return interfaces;
    }

    public String getSourceFile() {
        return sourceFile;
    }

    public String getNestHost() {
        return nestHost;
    }

    public List<String> getNestMembers() {
        return nestMembers;
    }

    public List<FieldInfo> getFields() {
        return fields;
    }

    public List<MethodInfo> getMethods() {
        return methods;
    }

    public List<AnnotationInfo> getAnnotations() {
        return annotations;
    }
}
