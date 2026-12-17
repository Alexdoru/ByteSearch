package bytesearch.core.load;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;
import org.objectweb.asm.tree.analysis.BasicValue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Tracks the constants reflective lookups use (SPEC §A4.6): strings, class literals (including {@code Class.forName}
 * of a constant and the primitive {@code X.TYPE}), {@code int}s, {@code null}, {@code String[]}/{@code Class[]}
 * arrays filled with constant indexes, and {@code MethodType.methodType} of constants. Everything else, and any
 * value that differs between two paths, is unknown.
 */
final class ConstantInterpreter extends BasicInterpreter {

    /** The constant of a value nobody can tell statically. */
    static final Object UNKNOWN = new Object() {
        @Override
        public String toString() {
            return "UNKNOWN";
        }
    };
    static final Object NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    private static final int MAX_ARRAY = 256;
    private static final Type OBJECT = BasicValue.REFERENCE_VALUE.getType();
    private static final String METHOD_TYPE = "java/lang/invoke/MethodType";
    private static final Map<String, Type> PRIMITIVE_TYPES = Map.of(
            "java/lang/Boolean", Type.BOOLEAN_TYPE, "java/lang/Byte", Type.BYTE_TYPE,
            "java/lang/Character", Type.CHAR_TYPE, "java/lang/Short", Type.SHORT_TYPE,
            "java/lang/Integer", Type.INT_TYPE, "java/lang/Long", Type.LONG_TYPE,
            "java/lang/Float", Type.FLOAT_TYPE, "java/lang/Double", Type.DOUBLE_TYPE,
            "java/lang/Void", Type.VOID_TYPE);

    ConstantInterpreter() {
        super(Opcodes.ASM9);
    }

    static Object constant(BasicValue value) {
        return value instanceof ConstValue constant ? constant.constant : UNKNOWN;
    }

    @Override
    public BasicValue newOperation(AbstractInsnNode insn) throws AnalyzerException {
        switch (insn.getOpcode()) {
            case Opcodes.ACONST_NULL:
                return new ConstValue(OBJECT, NULL);
            case Opcodes.ICONST_M1, Opcodes.ICONST_0, Opcodes.ICONST_1, Opcodes.ICONST_2, Opcodes.ICONST_3,
                 Opcodes.ICONST_4, Opcodes.ICONST_5:
                return new ConstValue(Type.INT_TYPE, insn.getOpcode() - Opcodes.ICONST_0);
            case Opcodes.BIPUSH, Opcodes.SIPUSH:
                return new ConstValue(Type.INT_TYPE, ((IntInsnNode) insn).operand);
            case Opcodes.LDC:
                final Object cst = ((LdcInsnNode) insn).cst;
                if (cst instanceof String string) {
                    return new ConstValue(OBJECT, string);
                }
                if (cst instanceof Integer integer) {
                    return new ConstValue(Type.INT_TYPE, integer);
                }
                if (cst instanceof Type type && (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY)) {
                    return new ConstValue(OBJECT, new ClassConst(type));
                }
                break;
            case Opcodes.GETSTATIC:
                final FieldInsnNode field = (FieldInsnNode) insn;
                final Type primitive = PRIMITIVE_TYPES.get(field.owner);
                if (primitive != null && field.name.equals("TYPE") && field.desc.equals("Ljava/lang/Class;")) {
                    return new ConstValue(OBJECT, new ClassConst(primitive));
                }
                break;
            default:
                break;
        }
        return super.newOperation(insn);
    }

    @Override
    public BasicValue unaryOperation(AbstractInsnNode insn, BasicValue value) throws AnalyzerException {
        if (insn.getOpcode() == Opcodes.CHECKCAST && value instanceof ConstValue) {
            return value;
        }
        if (insn.getOpcode() == Opcodes.ANEWARRAY && constant(value) instanceof Integer size
                && size >= 0 && size <= MAX_ARRAY) {
            final String element = ((TypeInsnNode) insn).desc;
            if (element.equals("java/lang/String") || element.equals("java/lang/Class")) {
                return new ConstValue(OBJECT, new ArrayConst(size));
            }
        }
        return super.unaryOperation(insn, value);
    }

    @Override
    public BasicValue ternaryOperation(AbstractInsnNode insn, BasicValue value1, BasicValue value2,
                                       BasicValue value3) throws AnalyzerException {
        if (insn.getOpcode() == Opcodes.AASTORE && constant(value1) instanceof ArrayConst array) {
            if (constant(value2) instanceof Integer index && index >= 0 && index < array.elements.length) {
                array.elements[index] = constant(value3);
            } else {
                Arrays.fill(array.elements, UNKNOWN);
            }
        }
        return super.ternaryOperation(insn, value1, value2, value3);
    }

    @Override
    public BasicValue naryOperation(AbstractInsnNode insn, List<? extends BasicValue> values)
            throws AnalyzerException {
        if (insn instanceof MethodInsnNode call) {
            if (call.owner.equals("java/lang/Class") && call.name.equals("forName") && !values.isEmpty()
                    && constant(values.get(0)) instanceof String name) {
                return new ConstValue(OBJECT, new ClassConst(Type.getObjectType(name.replace('.', '/'))));
            }
            if (call.owner.equals(METHOD_TYPE) && call.name.equals("methodType")) {
                final String desc = methodType(call.desc, values);
                if (desc != null) {
                    return new ConstValue(OBJECT, new MethodTypeConst(desc));
                }
            }
        }
        return super.naryOperation(insn, values);
    }

    /** {@code methodType(r)}, {@code (r, p)}, {@code (r, p[])} and {@code (r, p0, p[])} of constants. */
    private static String methodType(String callDesc, List<? extends BasicValue> values) {
        final Type[] args = Type.getArgumentTypes(callDesc);
        if (values.isEmpty() || !(constant(values.get(0)) instanceof ClassConst returnType)) {
            return null;
        }
        final StringBuilder params = new StringBuilder();
        for (int i = 1; i < values.size(); i++) {
            final Object value = constant(values.get(i));
            if (value instanceof ClassConst param && args[i].getDescriptor().equals("Ljava/lang/Class;")) {
                params.append(param.type().getDescriptor());
            } else if (args[i].getDescriptor().equals("[Ljava/lang/Class;")) {
                final String array = classArray(value);
                if (array == null) {
                    return null;
                }
                params.append(array);
            } else {
                return null;
            }
        }
        return "(" + params + ")" + returnType.type().getDescriptor();
    }

    /** The descriptors of a constant {@code Class[]}, concatenated; {@code null} counts as empty. */
    static String classArray(Object value) {
        if (value == NULL) {
            return "";
        }
        if (!(value instanceof ArrayConst array)) {
            return null;
        }
        final StringBuilder result = new StringBuilder();
        for (final Object element : array.elements) {
            if (!(element instanceof ClassConst type)) {
                return null;
            }
            result.append(type.type().getDescriptor());
        }
        return result.toString();
    }

    @Override
    public BasicValue merge(BasicValue value1, BasicValue value2) {
        if (value1 instanceof ConstValue constant1) {
            if (value1.equals(value2) || constant1.constant == UNKNOWN && Objects.equals(value1.getType(),
                    value2.getType())) {
                return value1;
            }
            final BasicValue merged = super.merge(plain(value1), plain(value2));
            return merged == BasicValue.UNINITIALIZED_VALUE ? merged : new ConstValue(merged.getType(), UNKNOWN);
        }
        return super.merge(value1, plain(value2));
    }

    private static BasicValue plain(BasicValue value) {
        return value instanceof ConstValue ? new BasicValue(value.getType()) : value;
    }

    /** A class literal; {@code type} may be primitive or an array. */
    record ClassConst(Type type) {
    }

    record MethodTypeConst(String desc) {
    }

    /** A {@code String[]} or {@code Class[]} whose elements are filled in as the code stores them. */
    static final class ArrayConst {

        final Object[] elements;

        ArrayConst(int size) {
            elements = new Object[size];
            Arrays.fill(elements, UNKNOWN);
        }
    }

    /**
     * A value with a constant. Unlike {@link BasicValue}, equality includes the constant: the analyzer keeps a merged
     * value only if it's equal to the old one.
     */
    static final class ConstValue extends BasicValue {

        final Object constant;

        ConstValue(Type type, Object constant) {
            super(type);
            this.constant = constant;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ConstValue value && Objects.equals(getType(), value.getType())
                    && constant.equals(value.constant);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getType(), constant);
        }
    }
}
