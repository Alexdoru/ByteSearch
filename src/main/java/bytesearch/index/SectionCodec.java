package bytesearch.index;

import bytesearch.core.model.AnnotationInfo;
import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.FieldInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.model.StringInterner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Encodes the refmap and classes of one artifact into a self-contained section: its own string pool, then
 * the body. The pool starts with the artifact's reference pool unchanged, so the packed references are stored as is.
 */
final class SectionCodec {

    private static final int[] NO_REFS = new int[0];

    private static final int TAG_STRING = 's';
    private static final int TAG_BOOLEAN = 'Z';
    private static final int TAG_BYTE = 'B';
    private static final int TAG_CHAR = 'C';
    private static final int TAG_SHORT = 'S';
    private static final int TAG_INT = 'I';
    private static final int TAG_LONG = 'J';
    private static final int TAG_FLOAT = 'F';
    private static final int TAG_DOUBLE = 'D';
    private static final int TAG_TYPE = 'c';
    private static final int TAG_ENUM = 'e';
    private static final int TAG_ANNOTATION = '@';
    private static final int TAG_LIST = '[';

    private SectionCodec() {
    }

    static byte[] encode(Artifact artifact) {
        return new Encoder(artifact.getPool()).encode(artifact);
    }

    /** Adds the decoded refmap and classes to the (empty) artifact and sets its pool. */
    static void decode(byte[] section, Artifact artifact) {
        new Decoder(new ByteReader(section)).decode(artifact);
    }

    private static final class Encoder {

        private final Map<String, Integer> indexes = new HashMap<>();
        private final List<String> pool = new ArrayList<>();
        private final ByteWriter body = new ByteWriter();

        Encoder(String[] referencePool) {
            for (final String value : referencePool) {
                pool.add(value);
                indexes.putIfAbsent(value, pool.size() - 1);
            }
        }

        byte[] encode(Artifact artifact) {
            body.writeVarInt(artifact.getRefmap().size());
            for (final Map.Entry<String, Map<String, String>> mixin : artifact.getRefmap().entrySet()) {
                string(mixin.getKey());
                body.writeVarInt(mixin.getValue().size());
                for (final Map.Entry<String, String> entry : mixin.getValue().entrySet()) {
                    string(entry.getKey());
                    string(entry.getValue());
                }
            }
            body.writeVarInt(artifact.classes().size());
            for (final ClassInfo info : artifact.classes()) {
                encodeClass(info);
            }
            final ByteWriter out = new ByteWriter();
            out.writeVarInt(pool.size());
            for (final String value : pool) {
                out.writeChars(value);
            }
            out.writeBytes(body.toByteArray());
            return out.toByteArray();
        }

        private void encodeClass(ClassInfo info) {
            string(info.getName());
            body.writeVarInt(info.getAccess());
            body.writeVarInt(info.getMajorVersion());
            string(info.getSuperName());
            strings(info.getInterfaces());
            string(info.getSourceFile());
            string(info.getNestHost());
            strings(info.getNestMembers());
            annotations(info.getAnnotations());
            body.writeVarInt(info.getFields().size());
            for (final FieldInfo field : info.getFields()) {
                string(field.name());
                string(field.desc());
                body.writeVarInt(field.access());
                annotations(field.annotations());
            }
            body.writeVarInt(info.getMethods().size());
            for (final MethodInfo method : info.getMethods()) {
                string(method.name());
                string(method.desc());
                body.writeVarInt(method.access());
                annotations(method.annotations());
                body.writeVarInt(method.parameterAnnotations().size());
                for (final List<AnnotationInfo> parameter : method.parameterAnnotations()) {
                    annotations(parameter);
                }
                body.writeBoolean(method.annotationDefault() != null);
                if (method.annotationDefault() != null) {
                    value(method.annotationDefault());
                }
                body.writeVarInt(method.refs().length);
                for (final int value : method.refs()) {
                    body.writeSignedVarInt(value);
                }
            }
        }

        /** Index + 1, so 0 stands for null. */
        private void string(String value) {
            if (value == null) {
                body.writeVarInt(0);
                return;
            }
            Integer index = indexes.get(value);
            if (index == null) {
                index = pool.size();
                pool.add(value);
                indexes.put(value, index);
            }
            body.writeVarInt(index + 1);
        }

        private void strings(List<String> values) {
            body.writeVarInt(values.size());
            for (final String value : values) {
                string(value);
            }
        }

        private void annotations(List<AnnotationInfo> annotations) {
            body.writeVarInt(annotations.size());
            for (final AnnotationInfo annotation : annotations) {
                annotation(annotation);
            }
        }

        private void annotation(AnnotationInfo annotation) {
            string(annotation.desc());
            body.writeBoolean(annotation.visible());
            body.writeVarInt(annotation.values().size());
            for (final Map.Entry<String, Object> entry : annotation.values().entrySet()) {
                string(entry.getKey());
                value(entry.getValue());
            }
        }

        private void value(Object value) {
            if (value instanceof String s) {
                body.writeByte(TAG_STRING);
                string(s);
            } else if (value instanceof Boolean b) {
                body.writeByte(TAG_BOOLEAN);
                body.writeBoolean(b);
            } else if (value instanceof Byte b) {
                body.writeByte(TAG_BYTE);
                body.writeByte(b);
            } else if (value instanceof Character c) {
                body.writeByte(TAG_CHAR);
                body.writeVarInt(c);
            } else if (value instanceof Short s) {
                body.writeByte(TAG_SHORT);
                body.writeSignedVarInt(s);
            } else if (value instanceof Integer i) {
                body.writeByte(TAG_INT);
                body.writeSignedVarInt(i);
            } else if (value instanceof Long l) {
                body.writeByte(TAG_LONG);
                body.writeSignedVarLong(l);
            } else if (value instanceof Float f) {
                body.writeByte(TAG_FLOAT);
                body.writeInt(Float.floatToRawIntBits(f));
            } else if (value instanceof Double d) {
                body.writeByte(TAG_DOUBLE);
                body.writeLong(Double.doubleToRawLongBits(d));
            } else if (value instanceof AnnotationInfo.TypeValue type) {
                body.writeByte(TAG_TYPE);
                string(type.desc());
            } else if (value instanceof AnnotationInfo.EnumValue enumValue) {
                body.writeByte(TAG_ENUM);
                string(enumValue.desc());
                string(enumValue.value());
            } else if (value instanceof AnnotationInfo nested) {
                body.writeByte(TAG_ANNOTATION);
                annotation(nested);
            } else if (value instanceof List<?> list) {
                body.writeByte(TAG_LIST);
                body.writeVarInt(list.size());
                for (final Object item : list) {
                    value(item);
                }
            } else {
                throw new IllegalArgumentException("Unsupported annotation value " + value);
            }
        }
    }

    private static final class Decoder {

        private final ByteReader in;
        private String[] pool;

        Decoder(ByteReader in) {
            this.in = in;
        }

        void decode(Artifact artifact) {
            final int poolSize = in.readCount();
            pool = new String[poolSize];
            for (int i = 0; i < poolSize; i++) {
                pool[i] = StringInterner.intern(in.readChars());
            }
            artifact.setPool(pool);
            final int refmapClassCount = in.readCount();
            for (int i = 0; i < refmapClassCount; i++) {
                final String mixinClass = string();
                final int entryCount = in.readCount();
                for (int j = 0; j < entryCount; j++) {
                    artifact.addRefmapEntry(mixinClass, string(), string());
                }
            }
            final int classCount = in.readCount();
            for (int i = 0; i < classCount; i++) {
                artifact.addClass(decodeClass(artifact));
            }
            if (!in.atEnd()) {
                throw new IndexCorruptException("trailing data in section of " + artifact.getOrigin());
            }
        }

        private ClassInfo decodeClass(Artifact artifact) {
            final String name = string();
            final int access = in.readVarInt();
            final int majorVersion = in.readVarInt();
            final String superName = string();
            final List<String> interfaces = strings();
            final String sourceFile = string();
            final String nestHost = string();
            final List<String> nestMembers = strings();
            final List<AnnotationInfo> annotations = annotations();
            final int fieldCount = in.readCount();
            final List<FieldInfo> fields = new ArrayList<>(fieldCount);
            for (int i = 0; i < fieldCount; i++) {
                fields.add(new FieldInfo(name, string(), string(), in.readVarInt(), annotations()));
            }
            final int methodCount = in.readCount();
            final List<MethodInfo> methods = new ArrayList<>(methodCount);
            for (int i = 0; i < methodCount; i++) {
                final String methodName = string();
                final String desc = string();
                final int methodAccess = in.readVarInt();
                final List<AnnotationInfo> methodAnnotations = annotations();
                final int parameterCount = in.readCount();
                final List<List<AnnotationInfo>> parameterAnnotations = new ArrayList<>(parameterCount);
                for (int p = 0; p < parameterCount; p++) {
                    parameterAnnotations.add(annotations());
                }
                final Object annotationDefault = in.readBoolean() ? value() : null;
                final int refCount = in.readCount();
                final int[] refs = refCount == 0 ? NO_REFS : new int[refCount];
                for (int r = 0; r < refCount; r++) {
                    refs[r] = in.readSignedVarInt();
                }
                methods.add(new MethodInfo(name, methodName, desc, methodAccess, methodAnnotations,
                        parameterCount == 0 ? List.of() : List.copyOf(parameterAnnotations), annotationDefault,
                        refs));
            }
            return new ClassInfo(artifact, name, access, majorVersion, superName, interfaces, sourceFile, nestHost,
                    nestMembers, fields, methods, annotations);
        }

        private String string() {
            final int index = in.readVarInt();
            if (index == 0) {
                return null;
            }
            if (index < 0 || index > pool.length) {
                throw new IndexCorruptException("string index out of range");
            }
            return pool[index - 1];
        }

        private List<String> strings() {
            final int count = in.readCount();
            if (count == 0) {
                return List.of();
            }
            final List<String> result = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                result.add(string());
            }
            return result;
        }

        private List<AnnotationInfo> annotations() {
            final int count = in.readCount();
            if (count == 0) {
                return List.of();
            }
            final List<AnnotationInfo> result = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                result.add(annotation());
            }
            return List.copyOf(result);
        }

        private AnnotationInfo annotation() {
            final String desc = string();
            final boolean visible = in.readBoolean();
            final int count = in.readCount();
            final Map<String, Object> values = count == 0 ? Map.of() : new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                values.put(string(), value());
            }
            return new AnnotationInfo(desc, visible, values);
        }

        private Object value() {
            final int tag = in.readByte();
            return switch (tag) {
                case TAG_STRING -> string();
                case TAG_BOOLEAN -> in.readBoolean();
                case TAG_BYTE -> (byte) in.readByte();
                case TAG_CHAR -> (char) in.readVarInt();
                case TAG_SHORT -> (short) in.readSignedVarInt();
                case TAG_INT -> in.readSignedVarInt();
                case TAG_LONG -> in.readSignedVarLong();
                case TAG_FLOAT -> Float.intBitsToFloat(in.readInt());
                case TAG_DOUBLE -> Double.longBitsToDouble(in.readLong());
                case TAG_TYPE -> new AnnotationInfo.TypeValue(string());
                case TAG_ENUM -> new AnnotationInfo.EnumValue(string(), string());
                case TAG_ANNOTATION -> annotation();
                case TAG_LIST -> {
                    final int count = in.readCount();
                    final List<Object> list = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        list.add(value());
                    }
                    yield list;
                }
                default -> throw new IndexCorruptException("unknown annotation value tag " + tag);
            };
        }
    }
}
