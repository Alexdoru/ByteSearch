package bytesearch.core.load;

import bytesearch.core.model.AnnotationInfo;
import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.FieldInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.model.RefTable;
import bytesearch.core.model.StringInterner;
import bytesearch.core.model.StringPool;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Parses class files into {@link ClassInfo}s. */
public final class ClassParser {

    private static final int[] NO_REFS = new int[0];

    private ClassParser() {
    }

    /**
     * @param pool the artifact's string pool, or null to skip method bodies (no references are extracted)
     * @throws RuntimeException if ASM can't parse the class
     */
    public static ClassInfo parse(byte[] bytes, Artifact artifact, StringPool pool) {
        final ClassReader reader = new ClassReader(bytes);
        final Collector collector = new Collector(artifact, pool);
        final int flags = pool == null
                ? ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG
                : ClassReader.SKIP_FRAMES;
        reader.accept(collector, flags);
        return collector.build();
    }

    private static String intern(String value) {
        return StringInterner.intern(value);
    }

    private static List<String> internAll(String[] values) {
        if (values == null || values.length == 0) {
            return List.of();
        }
        return Arrays.stream(values).map(ClassParser::intern).toList();
    }

    private static final class Collector extends ClassVisitor {

        private final Artifact artifact;
        private final StringPool pool;
        private final List<FieldInfo> fields = new ArrayList<>();
        private final List<MethodInfo> methods = new ArrayList<>();
        private final List<AnnotationInfo> annotations = new ArrayList<>();
        private final List<String> nestMembers = new ArrayList<>();
        private String name;
        private int access;
        private int majorVersion;
        private String superName;
        private List<String> interfaces = List.of();
        private String sourceFile;
        private String nestHost;

        Collector(Artifact artifact, StringPool pool) {
            super(Opcodes.ASM9);
            this.artifact = artifact;
            this.pool = pool;
        }

        @Override
        public void visit(int version, int classAccess, String className, String signature, String superClass,
                          String[] superInterfaces) {
            this.majorVersion = version & 0xFFFF;
            this.access = classAccess;
            this.name = intern(className);
            this.superName = intern(superClass);
            this.interfaces = internAll(superInterfaces);
        }

        @Override
        public void visitSource(String source, String debug) {
            this.sourceFile = intern(source);
        }

        @Override
        public void visitNestHost(String host) {
            this.nestHost = intern(host);
        }

        @Override
        public void visitNestMember(String member) {
            nestMembers.add(intern(member));
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            return AnnotationCollector.forAnnotation(descriptor, visible, annotations);
        }

        @Override
        public FieldVisitor visitField(int fieldAccess, String fieldName, String descriptor, String signature,
                                       Object value) {
            final List<AnnotationInfo> fieldAnnotations = new ArrayList<>();
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDesc, boolean visible) {
                    return AnnotationCollector.forAnnotation(annotationDesc, visible, fieldAnnotations);
                }

                @Override
                public void visitEnd() {
                    fields.add(new FieldInfo(name, intern(fieldName), intern(descriptor), fieldAccess,
                            fieldAnnotations.isEmpty() ? List.of() : List.copyOf(fieldAnnotations)));
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int methodAccess, String methodName, String descriptor, String signature,
                                         String[] exceptions) {
            final List<AnnotationInfo> methodAnnotations = new ArrayList<>();
            final RefTable.Builder refs = pool == null ? null : new RefTable.Builder();
            final MethodVisitor collector = new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDesc, boolean visible) {
                    return AnnotationCollector.forAnnotation(annotationDesc, visible, methodAnnotations);
                }

                @Override
                public void visitEnd() {
                    methods.add(new MethodInfo(name, intern(methodName), intern(descriptor), methodAccess,
                            methodAnnotations.isEmpty() ? List.of() : List.copyOf(methodAnnotations),
                            refs == null ? NO_REFS : refs.toArray()));
                }
            };
            return refs == null ? collector : new ReferenceExtractor(collector, pool, refs);
        }

        ClassInfo build() {
            return new ClassInfo(artifact, name, access, majorVersion, superName, interfaces, sourceFile, nestHost,
                    nestMembers, fields, methods, annotations);
        }
    }
}
