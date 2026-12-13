package bytesearch.core.world;

import bytesearch.core.load.JdkClassSource;
import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * An ordered set of artifacts used for resolution (SPEC §A3.4): target -> platform -> JDK -> classpath, except
 * that {@code java/**} always comes from the JDK, since the JVM refuses to define those classes anywhere else.
 */
public final class World {

    private final String label;
    private final Map<String, ClassInfo> targetClasses = new HashMap<>();
    private final List<Artifact> target;
    private final ClassIndex index;
    private final JdkClassSource jdk;
    private final Set<String> targetNames;
    private final Predicate<String> definitelyMissing;

    /**
     * @param target      this world's version of the target artifacts, nested ones included
     * @param targetNames every class name defined by any version of the target; a missing class with one of
     *                    these names is definitely missing rather than unknown
     */
    public World(String label, List<Artifact> target, ClassIndex index, JdkClassSource jdk, Set<String> targetNames) {
        this(label, target, index, jdk, targetNames, targetNames::contains);
    }

    /**
     * @param targetNames       class names whose lookups make an evaluation differ between OLD and NEW (see {@link Trace})
     * @param definitelyMissing which classes absent from the world are FAILED rather than UNKNOWN
     */
    public World(String label, List<Artifact> target, ClassIndex index, JdkClassSource jdk, Set<String> targetNames,
                 Predicate<String> definitelyMissing) {
        this.label = label;
        this.target = List.copyOf(target);
        this.index = index;
        this.jdk = jdk;
        this.targetNames = Set.copyOf(targetNames);
        this.definitelyMissing = definitelyMissing;
        for (final Artifact artifact : target) {
            for (final ClassInfo info : artifact.classes()) {
                targetClasses.putIfAbsent(info.getName(), info);
            }
        }
    }

    public ClassInfo find(String name, Trace trace) {
        trace.visit(name);
        return find(name);
    }

    public ClassInfo find(String name) {
        if (name.startsWith("java/")) {
            return jdk.find(name);
        }
        ClassInfo info = targetClasses.get(name);
        if (info == null) {
            info = index.findPlatform(name);
        }
        if (info == null) {
            info = jdk.find(name);
        }
        if (info == null) {
            info = index.findClasspath(name);
        }
        return info;
    }

    public boolean isDefinitelyMissing(String name) {
        return definitelyMissing.test(name);
    }

    public Trace newTrace() {
        return new Trace(targetNames);
    }

    @Override
    public String toString() {
        return label;
    }

    public String getLabel() {
        return label;
    }

    public List<Artifact> getTarget() {
        return target;
    }

    public ClassIndex getIndex() {
        return index;
    }

    public Set<String> getTargetNames() {
        return targetNames;
    }
}
