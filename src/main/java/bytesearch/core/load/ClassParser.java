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
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Parses class files into {@link ClassInfo}s. */
public final class ClassParser {

    private static final int[] NO_REFS = new int[0];

    private ClassParser() {
    }

    /**
     * @param pool           the artifact's string pool, or null to skip method bodies (no references are extracted)
     * @param reflectionApis the APIs whose calls become reflection facts; unused without a pool
     * @throws RuntimeException if ASM can't parse the class
     */
    public static ClassInfo parse(byte[] bytes, Artifact artifact, StringPool pool, ReflectionApis reflectionApis) {
        final ClassReader reader = new ClassReader(bytes);
        final Collector collector = new Collector(artifact, pool, reflectionApis);
        final int flags = pool == null
                ? ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG
                : ClassReader.SKIP_FRAMES;
        reader.accept(collector, flags);
        if (!collector.reflective.isEmpty()) {
            addReflectionFacts(reader, collector, reflectionApis);
        }
        return collector.build();
    }

    /**
     * A second pass over the methods that call a reflection API, which alone get a tree and a data-flow analysis:
     * appends their reflection facts to their references.
     */
    private static void addReflectionFacts(ClassReader reader, Collector collector, ReflectionApis reflectionApis) {
        final Map<String, MethodNode> nodes = new HashMap<>();
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                                             String[] exceptions) {
                if (!collector.reflective.contains(name + descriptor)) {
                    return null;
                }
                final MethodNode node = new MethodNode(Opcodes.ASM9, access, name, descriptor, signature, exceptions);
                nodes.put(name + descriptor, node);
                return node;
            }
        }, ClassReader.SKIP_FRAMES);
        for (int i = 0; i < collector.methods.size(); i++) {
            final MethodInfo method = collector.methods.get(i);
            final MethodNode node = nodes.get(method.name() + method.desc());
            if (node == null) {
                continue;
            }
            final List<ReflectionExtractor.Found> found = ReflectionExtractor.extract(collector.name, node,
                    reflectionApis);
            if (found.isEmpty()) {
                continue;
            }
            final RefTable.Builder refs = new RefTable.Builder();
            refs.addAll(method.refs());
            for (final ReflectionExtractor.Found fact : found) {
                fact.fact().addTo(refs, collector.pool, fact.line());
            }
            collector.methods.set(i, new MethodInfo(method.owner(), method.name(), method.desc(), method.access(),
                    method.annotations(), method.parameterAnnotations(), method.annotationDefault(), refs.toArray()));
        }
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

    private static List<List<AnnotationInfo>> copyParameterAnnotations(List<List<AnnotationInfo>> parameters) {
        if (parameters.isEmpty()) {
            return List.of();
        }
        return parameters.stream().map(List::copyOf).toList();
    }

    private static final class Collector extends ClassVisitor {

        private final Artifact artifact;
        private final StringPool pool;
        private final ReflectionApis reflectionApis;
        private final List<FieldInfo> fields = new ArrayList<>();
        private final List<MethodInfo> methods = new ArrayList<>();
        private final List<AnnotationInfo> annotations = new ArrayList<>();
        private final List<String> nestMembers = new ArrayList<>();
        /** Name + descriptor of the methods that call a reflection API. */
        private final Set<String> reflective = new HashSet<>();
        private String name;
        private int access;
        private int majorVersion;
        private String superName;
        private List<String> interfaces = List.of();
        private String sourceFile;
        private String nestHost;

        Collector(Artifact artifact, StringPool pool, ReflectionApis reflectionApis) {
            super(Opcodes.ASM9);
            this.artifact = artifact;
            this.pool = pool;
            this.reflectionApis = reflectionApis;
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
            final List<List<AnnotationInfo>> parameterAnnotations = new ArrayList<>();
            final Object[] annotationDefault = new Object[1];
            final RefTable.Builder refs = pool == null ? null : new RefTable.Builder();
            final MethodVisitor collector = new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDesc, boolean visible) {
                    return AnnotationCollector.forAnnotation(annotationDesc, visible, methodAnnotations);
                }

                @Override
                public AnnotationVisitor visitParameterAnnotation(int parameter, String annotationDesc,
                                                                  boolean visible) {
                    while (parameterAnnotations.size() <= parameter) {
                        parameterAnnotations.add(new ArrayList<>());
                    }
                    return AnnotationCollector.forAnnotation(annotationDesc, visible,
                            parameterAnnotations.get(parameter));
                }

                @Override
                public AnnotationVisitor visitAnnotationDefault() {
                    return AnnotationCollector.forDefault(value -> annotationDefault[0] = value);
                }

                @Override
                public void visitEnd() {
                    methods.add(new MethodInfo(name, intern(methodName), intern(descriptor), methodAccess,
                            methodAnnotations.isEmpty() ? List.of() : List.copyOf(methodAnnotations),
                            copyParameterAnnotations(parameterAnnotations), annotationDefault[0],
                            refs == null ? NO_REFS : refs.toArray()));
                }
            };
            return refs == null ? collector : new ReferenceExtractor(collector, pool, refs, reflectionApis,
                    () -> reflective.add(methodName + descriptor));
        }

        ClassInfo build() {
            return new ClassInfo(artifact, name, access, majorVersion, superName, interfaces, sourceFile, nestHost,
                    nestMembers, fields, methods, annotations);
        }
    }
}
