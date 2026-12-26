package bytesearch.support;

import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.load.JdkClassSource;
import bytesearch.core.model.Artifact;
import bytesearch.core.world.ClassIndex;
import bytesearch.core.world.World;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

public final class TestWorlds {

    private TestWorlds() {
    }

    /** A world whose classpath is the given jars, with no target. */
    public static World of(Set<String> targetNames, Path... jars) {
        final List<Artifact> artifacts = new ArtifactLoader(new Diagnostics()).loadAll(List.of(jars));
        return new World("TEST", List.of(), new ClassIndex(List.of(), artifacts), new JdkClassSource(null),
                targetNames);
    }

    public static Path jar(Path dir, String name, int release, String... sources) {
        return Fixture.writeJar(dir.resolve(name + ".jar"), Fixture.compile(dir, release, List.of(), List.of(sources)));
    }
}
