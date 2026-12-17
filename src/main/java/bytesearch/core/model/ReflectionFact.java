package bytesearch.core.model;

import java.util.List;

/**
 * A reflective lookup found in a method body (SPEC §A4.6), stored as a {@link ReferenceKind#REFLECTION} reference:
 * owner = the class names joined with {@code ;}, name = the member names joined with {@code /}, desc = the API
 * ({@code owner.name}), then a space and the member descriptor when it's known. Neither separator can appear in a
 * class or member name.
 *
 * @param classes    the looked-up class; for {@link ReflectionLookup#CLASS}, any of these names
 * @param names      any of these member names; empty for CLASS and CONSTRUCTOR
 * @param api        the reflection API, {@code owner.name}
 * @param memberDesc a field descriptor, a method descriptor, or only its parameters ({@code (I)}); null if unknown
 */
public record ReflectionFact(ReflectionLookup lookup, List<String> classes, List<String> names, String api,
                             String memberDesc) {

    private static final ReflectionLookup[] LOOKUPS = ReflectionLookup.values();

    public ReflectionFact {
        classes = List.copyOf(classes);
        names = List.copyOf(names);
    }

    public static ReflectionFact of(Reference ref) {
        final int space = ref.desc().indexOf(' ');
        return new ReflectionFact(LOOKUPS[ref.opcode()], List.of(ref.owner().split(";")),
                ref.name() == null ? List.of() : List.of(ref.name().split("/")),
                space < 0 ? ref.desc() : ref.desc().substring(0, space),
                space < 0 ? null : ref.desc().substring(space + 1));
    }

    public void addTo(RefTable.Builder refs, StringPool pool, int line) {
        refs.add(RefTable.pack(ReferenceKind.REFLECTION, Via.DIRECT, lookup.ordinal(), false, RefRole.NONE, false),
                pool.index(String.join(";", classes)),
                pool.index(names.isEmpty() ? null : String.join("/", names)),
                pool.index(memberDesc == null ? api : api + " " + memberDesc),
                line);
    }

    /** {@code owner.name desc} for display, with alternative names joined by {@code " / "}. */
    public String targetDisplay() {
        if (lookup == ReflectionLookup.CLASS) {
            return String.join(" / ", classes);
        }
        final String member = lookup == ReflectionLookup.CONSTRUCTOR ? "<init>" : String.join(" / ", names);
        return classes.get(0) + "." + member + (memberDesc == null ? "" : " " + memberDesc);
    }
}
