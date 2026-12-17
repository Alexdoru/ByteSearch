package bytesearch.core.load;

import bytesearch.core.model.Descriptors;
import bytesearch.core.model.RefRole;
import bytesearch.core.model.RefTable;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.model.StringPool;
import bytesearch.core.model.Via;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * Emits the references of one method body into a {@link RefTable.Builder}, unpacking invokedynamic and
 * ConstantDynamic recursively (SPEC §A3.3.1).
 */
class ReferenceExtractor extends MethodVisitor {

    private static final String LAMBDA_METAFACTORY = "java/lang/invoke/LambdaMetafactory";
    private static final int FLAG_MARKERS = 1 << 1;
    private static final int FLAG_BRIDGES = 1 << 2;

    private final StringPool pool;
    private final RefTable.Builder refs;
    private final ReflectionApis reflectionApis;
    private final Runnable onReflectionCall;
    private int line;

    /** @param onReflectionCall run for each call to one of the reflection APIs */
    ReferenceExtractor(MethodVisitor delegate, StringPool pool, RefTable.Builder refs, ReflectionApis reflectionApis,
                       Runnable onReflectionCall) {
        super(Opcodes.ASM9, delegate);
        this.pool = pool;
        this.refs = refs;
        this.reflectionApis = reflectionApis;
        this.onReflectionCall = onReflectionCall;
    }

    @Override
    public void visitLineNumber(int lineNumber, Label start) {
        line = lineNumber;
        super.visitLineNumber(lineNumber, start);
    }

    @Override
    public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
        if (type != null) {
            typeRef(type, Opcodes.NOP, Via.DIRECT, RefRole.NONE, false);
        }
        super.visitTryCatchBlock(start, end, handler, type);
    }

    @Override
    public void visitTypeInsn(int opcode, String type) {
        typeRef(type, opcode, Via.DIRECT, RefRole.NONE, false);
        super.visitTypeInsn(opcode, type);
    }

    @Override
    public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
        descriptorRef(descriptor, Opcodes.MULTIANEWARRAY, Via.DIRECT, RefRole.NONE, false);
        super.visitMultiANewArrayInsn(descriptor, numDimensions);
    }

    @Override
    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
        add(ReferenceKind.FIELD_ACCESS, Via.DIRECT, opcode, false, RefRole.NONE, false, owner, name, descriptor);
        super.visitFieldInsn(opcode, owner, name, descriptor);
    }

    @Override
    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
        add(ReferenceKind.METHOD_CALL, Via.DIRECT, opcode, isInterface, RefRole.NONE, false, owner, name, descriptor);
        if (!reflectionApis.find(owner, name, descriptor).isEmpty()) {
            onReflectionCall.run();
        }
        super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
    }

    @Override
    public void visitLdcInsn(Object value) {
        constant(value, Via.LDC, RefRole.NONE, false);
        super.visitLdcInsn(value);
    }

    @Override
    public void visitInvokeDynamicInsn(String name, String descriptor, Handle bsm, Object... args) {
        final boolean lambda = LAMBDA_METAFACTORY.equals(bsm.getOwner())
                && ("metafactory".equals(bsm.getName()) || "altMetafactory".equals(bsm.getName()));
        handleRef(bsm, Via.INVOKEDYNAMIC, RefRole.BOOTSTRAP, lambda);
        for (final Object arg : args) {
            constant(arg, Via.INVOKEDYNAMIC, RefRole.BSM_ARG, lambda);
        }
        methodTypeRefs(Type.getMethodType(descriptor), Via.INVOKEDYNAMIC, RefRole.CALLSITE_TYPE, lambda);
        if (lambda && args.length >= 3 && args[0] instanceof Type sam && sam.getSort() == Type.METHOD) {
            lambdaRefs(name, descriptor, "altMetafactory".equals(bsm.getName()), sam, args);
        }
        super.visitInvokeDynamicInsn(name, descriptor, bsm, args);
    }

    private void lambdaRefs(String name, String descriptor, boolean alt, Type sam, Object[] args) {
        final Type functionalInterface = Type.getMethodType(descriptor).getReturnType();
        if (functionalInterface.getSort() != Type.OBJECT) {
            return;
        }
        final String itf = functionalInterface.getInternalName();
        add(ReferenceKind.METHOD_CALL, Via.INVOKEDYNAMIC, Opcodes.INVOKEINTERFACE, true, RefRole.LAMBDA_SAM, true,
                itf, name, sam.getDescriptor());
        if (!alt || args.length < 4 || !(args[3] instanceof Integer flags)) {
            return;
        }
        int index = 4;
        if ((flags & FLAG_MARKERS) != 0 && index < args.length && args[index] instanceof Integer markerCount) {
            index++;
            for (int i = 0; i < markerCount && index < args.length; i++, index++) {
                if (args[index] instanceof Type marker && marker.getSort() == Type.OBJECT) {
                    add(ReferenceKind.TYPE, Via.INVOKEDYNAMIC, Opcodes.NOP, false, RefRole.LAMBDA_MARKER, true,
                            marker.getInternalName(), null, null);
                }
            }
        }
        if ((flags & FLAG_BRIDGES) != 0 && index < args.length && args[index] instanceof Integer bridgeCount) {
            index++;
            for (int i = 0; i < bridgeCount && index < args.length; i++, index++) {
                if (args[index] instanceof Type bridge && bridge.getSort() == Type.METHOD) {
                    add(ReferenceKind.METHOD_CALL, Via.INVOKEDYNAMIC, Opcodes.INVOKEINTERFACE, true,
                            RefRole.LAMBDA_BRIDGE, true, itf, name, bridge.getDescriptor());
                }
            }
        }
    }

    private void constant(Object value, Via via, RefRole role, boolean lambda) {
        if (value instanceof Type type) {
            if (type.getSort() == Type.METHOD) {
                methodTypeRefs(type, via, role, lambda);
            } else {
                descriptorRef(type.getDescriptor(), via == Via.LDC ? Opcodes.LDC : Opcodes.NOP, via, role, lambda);
            }
        } else if (value instanceof Handle handle) {
            handleRef(handle, via, role, lambda);
        } else if (value instanceof ConstantDynamic condy) {
            condyRefs(condy);
        } else if (value instanceof String string) {
            add(ReferenceKind.STRING_CONSTANT, via, Opcodes.LDC, false, role, lambda, string, null, null);
        }
    }

    private void condyRefs(ConstantDynamic condy) {
        handleRef(condy.getBootstrapMethod(), Via.CONSTANT_DYNAMIC, RefRole.BOOTSTRAP, false);
        for (int i = 0; i < condy.getBootstrapMethodArgumentCount(); i++) {
            constant(condy.getBootstrapMethodArgument(i), Via.CONSTANT_DYNAMIC, RefRole.BSM_ARG, false);
        }
        descriptorRef(condy.getDescriptor(), Opcodes.NOP, Via.CONSTANT_DYNAMIC, RefRole.BSM_ARG, false);
    }

    private void handleRef(Handle handle, Via via, RefRole role, boolean lambda) {
        add(ReferenceKind.METHOD_HANDLE, via, handle.getTag(), handle.isInterface(), role, lambda,
                handle.getOwner(), handle.getName(), handle.getDesc());
    }

    private void methodTypeRefs(Type methodType, Via via, RefRole role, boolean lambda) {
        for (final Type argument : methodType.getArgumentTypes()) {
            descriptorRef(argument.getDescriptor(), Opcodes.NOP, via, role, lambda);
        }
        descriptorRef(methodType.getReturnType().getDescriptor(), Opcodes.NOP, via, role, lambda);
    }

    private void typeRef(String internalNameOrArray, int opcode, Via via, RefRole role, boolean lambda) {
        final String className = Descriptors.elementClass(internalNameOrArray);
        if (className != null) {
            add(ReferenceKind.TYPE, via, opcode, false, role, lambda, className, null, null);
        }
    }

    private void descriptorRef(String descriptor, int opcode, Via via, RefRole role, boolean lambda) {
        final String className = Descriptors.descriptorClass(descriptor);
        if (className != null) {
            add(ReferenceKind.TYPE, via, opcode, false, role, lambda, className, null, null);
        }
    }

    private void add(ReferenceKind kind, Via via, int opcode, boolean itf, RefRole role, boolean lambda,
                     String owner, String name, String desc) {
        refs.add(RefTable.pack(kind, via, opcode, itf, role, lambda),
                pool.index(owner), pool.index(name), pool.index(desc), line);
    }
}
