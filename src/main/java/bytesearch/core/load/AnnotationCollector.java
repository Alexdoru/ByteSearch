package bytesearch.core.load;

import bytesearch.core.model.AnnotationInfo;
import bytesearch.core.model.StringInterner;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class AnnotationCollector extends AnnotationVisitor {

    private final Map<String, Object> values = new LinkedHashMap<>();
    private final Consumer<Map<String, Object>> onEnd;

    AnnotationCollector(Consumer<Map<String, Object>> onEnd) {
        super(Opcodes.ASM9);
        this.onEnd = onEnd;
    }

    static AnnotationCollector forAnnotation(String desc, boolean visible, List<AnnotationInfo> sink) {
        return new AnnotationCollector(values -> sink.add(new AnnotationInfo(StringInterner.intern(desc), visible, values)));
    }

    /** Collects an element's default value, which ASM visits as a single unnamed value. */
    static AnnotationCollector forDefault(Consumer<Object> sink) {
        return new AnnotationCollector(values -> sink.accept(values.isEmpty() ? null : values.values().iterator().next()));
    }

    @Override
    public void visit(String name, Object value) {
        values.put(name, convert(value));
    }

    @Override
    public void visitEnum(String name, String descriptor, String value) {
        values.put(name, new AnnotationInfo.EnumValue(StringInterner.intern(descriptor), value));
    }

    @Override
    public AnnotationVisitor visitAnnotation(String name, String descriptor) {
        return new AnnotationCollector(nested -> values.put(name,
                new AnnotationInfo(StringInterner.intern(descriptor), true, nested)));
    }

    @Override
    public AnnotationVisitor visitArray(String name) {
        final List<Object> list = new ArrayList<>();
        values.put(name, list);
        return new ArrayCollector(list);
    }

    @Override
    public void visitEnd() {
        onEnd.accept(values.isEmpty() ? Map.of() : values);
    }

    private static Object convert(Object value) {
        if (value instanceof Type type) {
            return new AnnotationInfo.TypeValue(StringInterner.intern(type.getDescriptor()));
        }
        if (value != null && value.getClass().isArray()) {
            final List<Object> list = new ArrayList<>();
            final int length = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < length; i++) {
                list.add(java.lang.reflect.Array.get(value, i));
            }
            return list;
        }
        return value;
    }

    private static final class ArrayCollector extends AnnotationVisitor {

        private final List<Object> list;

        ArrayCollector(List<Object> list) {
            super(Opcodes.ASM9);
            this.list = list;
        }

        @Override
        public void visit(String name, Object value) {
            list.add(convert(value));
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            list.add(new AnnotationInfo.EnumValue(StringInterner.intern(descriptor), value));
        }

        @Override
        public AnnotationVisitor visitAnnotation(String name, String descriptor) {
            return new AnnotationCollector(nested -> list.add(
                    new AnnotationInfo(StringInterner.intern(descriptor), true, nested)));
        }

        @Override
        public AnnotationVisitor visitArray(String name) {
            final List<Object> nested = new ArrayList<>();
            list.add(nested);
            return new ArrayCollector(nested);
        }
    }
}
