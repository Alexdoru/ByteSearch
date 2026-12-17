package bytesearch.core.model;

import java.util.Arrays;

/**
 * Compact reference storage: {@value #INTS_PER_REF} ints per reference,
 * {@code [packed, ownerIdx, nameIdx, descIdx, line]}, where the indexes point into the artifact's string pool
 * ({@code -1} for null) and {@code packed} holds kind, via, opcode/handle tag, itf, role and the lambda-site flag.
 */
public final class RefTable {

    public static final int INTS_PER_REF = 5;

    private static final int KIND_SHIFT = 0;
    private static final int VIA_SHIFT = 3;
    private static final int OPCODE_SHIFT = 5;
    private static final int ITF_SHIFT = 13;
    private static final int ROLE_SHIFT = 14;
    private static final int LAMBDA_SHIFT = 18;

    private static final ReferenceKind[] KINDS = ReferenceKind.values();
    private static final Via[] VIAS = Via.values();
    private static final RefRole[] ROLES = RefRole.values();

    private RefTable() {
    }

    public static int pack(ReferenceKind kind, Via via, int opcode, boolean itf, RefRole role, boolean lambdaSite) {
        return kind.ordinal() << KIND_SHIFT
                | via.ordinal() << VIA_SHIFT
                | (opcode & 0xFF) << OPCODE_SHIFT
                | (itf ? 1 : 0) << ITF_SHIFT
                | role.ordinal() << ROLE_SHIFT
                | (lambdaSite ? 1 : 0) << LAMBDA_SHIFT;
    }

    public static int count(int[] refs) {
        return refs.length / INTS_PER_REF;
    }

    public static Reference decode(int[] refs, int index, String[] pool, ClassInfo fromClass, MethodInfo fromMethod) {
        final int base = index * INTS_PER_REF;
        final int packed = refs[base];
        return new Reference(
                KINDS[(packed >>> KIND_SHIFT) & 0x7],
                str(pool, refs[base + 1]),
                str(pool, refs[base + 2]),
                str(pool, refs[base + 3]),
                (packed >>> OPCODE_SHIFT) & 0xFF,
                ((packed >>> ITF_SHIFT) & 1) != 0,
                VIAS[(packed >>> VIA_SHIFT) & 0x3],
                ROLES[(packed >>> ROLE_SHIFT) & 0xF],
                ((packed >>> LAMBDA_SHIFT) & 1) != 0,
                refs[base + 4],
                fromClass,
                fromMethod);
    }

    private static String str(String[] pool, int index) {
        return index < 0 ? null : pool[index];
    }

    public static final class Builder {

        private int[] data = new int[INTS_PER_REF * 8];
        private int size;

        public void add(int packed, int owner, int name, int desc, int line) {
            if (size + INTS_PER_REF > data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = packed;
            data[size++] = owner;
            data[size++] = name;
            data[size++] = desc;
            data[size++] = line;
        }

        /** Appends packed references as produced by {@link #toArray()}. */
        public void addAll(int[] packedRefs) {
            for (int i = 0; i < packedRefs.length; i += INTS_PER_REF) {
                add(packedRefs[i], packedRefs[i + 1], packedRefs[i + 2], packedRefs[i + 3], packedRefs[i + 4]);
            }
        }

        public int[] toArray() {
            return Arrays.copyOf(data, size);
        }
    }
}
