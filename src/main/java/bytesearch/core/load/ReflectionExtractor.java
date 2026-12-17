package bytesearch.core.load;

import bytesearch.core.load.ConstantInterpreter.ArrayConst;
import bytesearch.core.load.ConstantInterpreter.ClassConst;
import bytesearch.core.load.ConstantInterpreter.MethodTypeConst;
import bytesearch.core.model.ReflectionFact;
import bytesearch.core.model.ReflectionLookup;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds the reflective lookups of one method whose class and names are constants (SPEC §A4.6), with a data-flow
 * analysis of the method body. Only run on methods that call a reflection API.
 */
final class ReflectionExtractor {

    private ReflectionExtractor() {
    }

    /** A fact and the line of its call, 0 if unknown. */
    record Found(ReflectionFact fact, int line) {
    }

    /** @return the method's facts; empty if the analysis fails (unusual bytecode) */
    static List<Found> extract(String owner, MethodNode method, ReflectionApis apis) {
        final Frame<BasicValue>[] frames;
        try {
            frames = new Analyzer<>(new ConstantInterpreter()).analyze(owner, method);
        } catch (AnalyzerException | RuntimeException e) {
            return List.of();
        }
        final List<Found> found = new ArrayList<>();
        int line = 0;
        for (int i = 0; i < method.instructions.size(); i++) {
            final AbstractInsnNode insn = method.instructions.get(i);
            if (insn instanceof LineNumberNode lineNumber) {
                line = lineNumber.line;
            } else if (insn instanceof MethodInsnNode call && frames[i] != null) {
                for (final ReflectionApi api : apis.find(call.owner, call.name, call.desc)) {
                    final ReflectionFact fact = fact(api, call, frames[i]);
                    if (fact != null) {
                        found.add(new Found(fact, line));
                    }
                }
            }
        }
        return found;
    }

    private static ReflectionFact fact(ReflectionApi api, MethodInsnNode call, Frame<BasicValue> frame) {
        final int first = frame.getStackSize() - Type.getArgumentTypes(call.desc).length;
        final List<String> names = new ArrayList<>();
        for (final int nameArg : api.nameArgs()) {
            if (!addStrings(argument(frame, first, call, nameArg), names)) {
                return null;
            }
        }
        if (names.stream().anyMatch(name -> name.isEmpty() || name.indexOf(';') >= 0 || name.indexOf('[') >= 0
                || api.lookup() != ReflectionLookup.CLASS && (name.indexOf('/') >= 0 || name.indexOf('.') >= 0))) {
            return null;
        }
        if (api.lookup() == ReflectionLookup.CLASS) {
            return names.isEmpty() ? null : new ReflectionFact(ReflectionLookup.CLASS,
                    names.stream().map(name -> name.replace('.', '/')).toList(), List.of(), api.display(), null);
        }
        if (!(argument(frame, first, call, api.classArg()) instanceof ClassConst type)
                || type.type().getSort() != Type.OBJECT) {
            return null;
        }
        final String memberDesc = memberDesc(api, frame, first, call);
        if (api.lookup() == ReflectionLookup.CONSTRUCTOR) {
            if (memberDesc == null) {
                return null;
            }
            return new ReflectionFact(ReflectionLookup.CONSTRUCTOR, List.of(type.type().getInternalName()), List.of(),
                    api.display(), memberDesc.endsWith(")") ? memberDesc + "V" : memberDesc);
        }
        if (names.isEmpty()) {
            return null;
        }
        return new ReflectionFact(api.lookup(), List.of(type.type().getInternalName()), names, api.display(),
                memberDesc);
    }

    private static String memberDesc(ReflectionApi api, Frame<BasicValue> frame, int first, MethodInsnNode call) {
        if (api.paramTypesArg() >= 0) {
            final String params = ConstantInterpreter.classArray(argument(frame, first, call, api.paramTypesArg()));
            return params == null ? null : "(" + params + ")";
        }
        if (api.methodTypeArg() >= 0) {
            return argument(frame, first, call, api.methodTypeArg()) instanceof MethodTypeConst methodType
                    ? methodType.desc() : null;
        }
        if (api.fieldTypeArg() >= 0) {
            return argument(frame, first, call, api.fieldTypeArg()) instanceof ClassConst fieldType
                    ? fieldType.type().getDescriptor() : null;
        }
        return null;
    }

    /** The constant of argument {@code index}, or of the receiver for -1 on an instance call. */
    private static Object argument(Frame<BasicValue> frame, int first, MethodInsnNode call, int index) {
        if (index < 0) {
            return call.getOpcode() == Opcodes.INVOKESTATIC || first < 1
                    ? ConstantInterpreter.UNKNOWN
                    : ConstantInterpreter.constant(frame.getStack(first - 1));
        }
        final int slot = first + index;
        return slot < frame.getStackSize() ? ConstantInterpreter.constant(frame.getStack(slot))
                : ConstantInterpreter.UNKNOWN;
    }

    /** Adds a constant {@code String} or every element of a constant {@code String[]}; false if not constant. */
    private static boolean addStrings(Object value, List<String> names) {
        if (value instanceof String string) {
            names.add(string);
            return true;
        }
        if (!(value instanceof ArrayConst array) || array.elements.length == 0) {
            return false;
        }
        for (final Object element : array.elements) {
            if (!(element instanceof String string)) {
                return false;
            }
            names.add(string);
        }
        return true;
    }
}
