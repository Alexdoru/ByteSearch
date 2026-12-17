package bytesearch.core.load;

import bytesearch.core.model.ReflectionLookup;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The reflection APIs whose calls become reflection facts: the built-in JDK ones plus a config's (SPEC §A4.6). */
public final class ReflectionApis {

    private static final String CLASS = "java/lang/Class";
    private static final String LOOKUP = "java/lang/invoke/MethodHandles$Lookup";
    private static final String FIND_METHOD = "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)"
            + "Ljava/lang/invoke/MethodHandle;";
    private static final String FIND_FIELD = "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/Class;)"
            + "Ljava/lang/invoke/MethodHandle;";
    private static final List<ReflectionApi> JDK = List.of(
            api(CLASS, "forName", "(Ljava/lang/String;)Ljava/lang/Class;", ReflectionLookup.CLASS, -1, 0),
            api(CLASS, "forName", "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;",
                    ReflectionLookup.CLASS, -1, 0),
            api(CLASS, "forName", "(Ljava/lang/Module;Ljava/lang/String;)Ljava/lang/Class;",
                    ReflectionLookup.CLASS, -1, 1),
            api(CLASS, "getField", "(Ljava/lang/String;)Ljava/lang/reflect/Field;", ReflectionLookup.FIELD, -1, 0),
            api(CLASS, "getDeclaredField", "(Ljava/lang/String;)Ljava/lang/reflect/Field;",
                    ReflectionLookup.DECLARED_FIELD, -1, 0),
            new ReflectionApi(CLASS, "getMethod", "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
                    ReflectionLookup.METHOD, -1, List.of(0), 1, -1, -1),
            new ReflectionApi(CLASS, "getDeclaredMethod",
                    "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
                    ReflectionLookup.DECLARED_METHOD, -1, List.of(0), 1, -1, -1),
            new ReflectionApi(CLASS, "getConstructor", "([Ljava/lang/Class;)Ljava/lang/reflect/Constructor;",
                    ReflectionLookup.CONSTRUCTOR, -1, List.of(), 0, -1, -1),
            new ReflectionApi(CLASS, "getDeclaredConstructor", "([Ljava/lang/Class;)Ljava/lang/reflect/Constructor;",
                    ReflectionLookup.CONSTRUCTOR, -1, List.of(), 0, -1, -1),
            new ReflectionApi(LOOKUP, "findVirtual", FIND_METHOD, ReflectionLookup.METHOD, 0, List.of(1), -1, 2, -1),
            new ReflectionApi(LOOKUP, "findStatic", FIND_METHOD, ReflectionLookup.METHOD, 0, List.of(1), -1, 2, -1),
            new ReflectionApi(LOOKUP, "findSpecial", "(Ljava/lang/Class;Ljava/lang/String;"
                    + "Ljava/lang/invoke/MethodType;Ljava/lang/Class;)Ljava/lang/invoke/MethodHandle;",
                    ReflectionLookup.METHOD, 0, List.of(1), -1, 2, -1),
            new ReflectionApi(LOOKUP, "findGetter", FIND_FIELD, ReflectionLookup.FIELD, 0, List.of(1), -1, -1, 2),
            new ReflectionApi(LOOKUP, "findSetter", FIND_FIELD, ReflectionLookup.FIELD, 0, List.of(1), -1, -1, 2),
            new ReflectionApi(LOOKUP, "findStaticGetter", FIND_FIELD, ReflectionLookup.FIELD, 0, List.of(1), -1, -1,
                    2),
            new ReflectionApi(LOOKUP, "findStaticSetter", FIND_FIELD, ReflectionLookup.FIELD, 0, List.of(1), -1, -1,
                    2),
            new ReflectionApi(LOOKUP, "findConstructor",
                    "(Ljava/lang/Class;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;",
                    ReflectionLookup.CONSTRUCTOR, 0, List.of(), -1, 1, -1));

    public static final ReflectionApis BUILT_IN = new ReflectionApis(List.of());

    private final Map<String, List<ReflectionApi>> byName = new HashMap<>();

    private ReflectionApis(List<ReflectionApi> custom) {
        final List<ReflectionApi> all = new ArrayList<>(JDK);
        all.addAll(custom);
        for (final ReflectionApi api : all) {
            byName.computeIfAbsent(api.display(), k -> new ArrayList<>()).add(api);
        }
    }

    public static ReflectionApis withCustom(List<ReflectionApi> custom) {
        return custom.isEmpty() ? BUILT_IN : new ReflectionApis(custom);
    }

    /** Whether the API is one of the JDK's, whose failures throw the standard reflection exceptions. */
    public static boolean isBuiltIn(String api) {
        return api.startsWith(CLASS + ".") || api.startsWith(LOOKUP + ".");
    }

    List<ReflectionApi> find(String owner, String name, String desc) {
        final List<ReflectionApi> candidates = byName.get(owner + "." + name);
        if (candidates == null) {
            return List.of();
        }
        return candidates.stream().filter(api -> api.matches(owner, name, desc)).toList();
    }

    private static ReflectionApi api(String owner, String name, String desc, ReflectionLookup lookup, int classArg,
                                     int nameArg) {
        return new ReflectionApi(owner, name, desc, lookup, classArg, List.of(nameArg), -1, -1, -1);
    }
}
