package bytesearch.core.world;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The classes shared by every world of a run: platform and classpath (without the target), built once.
 * Lookups return the first definition in input order; every definition is kept to expose duplicates.
 */
public final class ClassIndex {

    private final List<Artifact> platform;
    private final List<Artifact> classpath;
    private final Map<String, ClassInfo> platformClasses = new HashMap<>();
    private final Map<String, ClassInfo> classpathClasses = new HashMap<>();
    private final Map<String, List<ClassInfo>> definitions = new LinkedHashMap<>();
    private final Map<String, Artifact> classpathPackages = new HashMap<>();

    /** @param platform and classpath: every artifact to index, nested ones included */
    public ClassIndex(List<Artifact> platform, List<Artifact> classpath) {
        this.platform = List.copyOf(platform);
        this.classpath = List.copyOf(classpath);
        index(platform, platformClasses);
        index(classpath, classpathClasses);
        for (final Artifact artifact : classpath) {
            for (final ClassInfo info : artifact.classes()) {
                classpathPackages.putIfAbsent(packageOf(info.getName()), artifact);
            }
        }
    }

    private void index(List<Artifact> artifacts, Map<String, ClassInfo> target) {
        for (final Artifact artifact : artifacts) {
            for (final ClassInfo info : artifact.classes()) {
                target.putIfAbsent(info.getName(), info);
                definitions.computeIfAbsent(info.getName(), k -> new ArrayList<>(1)).add(info);
            }
        }
    }

    /** Whether some classpath artifact defines a class in the package of the given class. */
    public boolean isClasspathPackage(String className) {
        return classpathPackages.containsKey(packageOf(className));
    }

    /** The first classpath artifact defining a class in the package of the given class, or null. */
    public Artifact classpathArtifactForPackage(String className) {
        return classpathPackages.get(packageOf(className));
    }

    private static String packageOf(String className) {
        final int slash = className.lastIndexOf('/');
        return slash < 0 ? "" : className.substring(0, slash);
    }

    public ClassInfo findPlatform(String name) {
        return platformClasses.get(name);
    }

    public ClassInfo findClasspath(String name) {
        return classpathClasses.get(name);
    }

    /** Classes defined in more than one platform/classpath artifact, with every definition in order. */
    public Map<String, List<ClassInfo>> duplicates() {
        final Map<String, List<ClassInfo>> result = new LinkedHashMap<>();
        definitions.forEach((name, defs) -> {
            if (defs.size() > 1) {
                result.put(name, List.copyOf(defs));
            }
        });
        return result;
    }

    public List<Artifact> getPlatform() {
        return platform;
    }

    public List<Artifact> getClasspath() {
        return classpath;
    }
}
