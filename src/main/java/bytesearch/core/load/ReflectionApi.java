package bytesearch.core.load;

import bytesearch.core.model.ReflectionLookup;

import java.util.List;

/**
 * A method that looks up a class or member reflectively (SPEC §A4.6). Argument indexes don't count the receiver;
 * -1 means "not used", and for {@code classArg} on an instance method it means the receiver.
 *
 * @param desc          picks one overload; null for every overload
 * @param classArg      the {@code Class} argument; unused for {@link ReflectionLookup#CLASS}
 * @param nameArgs      member names, or class names for CLASS: each a {@code String} or a {@code String[]}
 * @param paramTypesArg a {@code Class[]} of parameter types
 * @param methodTypeArg a {@code MethodType}
 * @param fieldTypeArg  a {@code Class}: the field type
 */
public record ReflectionApi(String owner, String name, String desc, ReflectionLookup lookup, int classArg,
                            List<Integer> nameArgs, int paramTypesArg, int methodTypeArg, int fieldTypeArg) {

    public ReflectionApi {
        nameArgs = List.copyOf(nameArgs);
    }

    boolean matches(String callOwner, String callName, String callDesc) {
        return owner.equals(callOwner) && name.equals(callName) && (desc == null || desc.equals(callDesc));
    }

    /** {@code owner.name}, as stored in {@link bytesearch.core.model.ReflectionFact#api()}. */
    public String display() {
        return owner + "." + name;
    }
}
