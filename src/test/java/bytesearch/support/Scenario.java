package bytesearch.support;

import bytesearch.analysis.CheckLinkageErrors;
import bytesearch.analysis.LinkageOptions;
import bytesearch.index.IndexBuilder;
import bytesearch.report.Finding;
import bytesearch.report.Report;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A check-linkage-errors fixture: a target artifact in an old and a new version, consumers compiled against the
 * old one, and optionally platform classes and compile-only stubs.
 */
public final class Scenario {

    private final Path dir;
    private final List<String> platform = new ArrayList<>();
    private final List<String> stubs = new ArrayList<>();
    private final List<String> oldSources = new ArrayList<>();
    private final List<String> newSources = new ArrayList<>();
    private final List<String> consumerSources = new ArrayList<>();
    private final Map<String, byte[]> consumerClasses = new LinkedHashMap<>();
    private final Map<String, byte[]> oldClasses = new LinkedHashMap<>();
    private final Map<String, byte[]> newClasses = new LinkedHashMap<>();
    private final Map<String, byte[]> consumerResources = new LinkedHashMap<>();
    private final Map<String, byte[]> newResources = new LinkedHashMap<>();
    private final List<String> dependency = new ArrayList<>();
    private final List<String> newDependency = new ArrayList<>();
    private boolean oldUsesNewDependency;
    private int release = 17;
    private int consumerRelease = -1;
    private boolean passPlatform = true;
    private Consumer<LinkageOptions.Builder> options = b -> { };
    private Path classpathDir;
    private Path newJar;
    private Path oldJar;
    private Path platformJar;
    private String log = "";
    private int indexRuns;

    public Scenario(Path dir) {
        this.dir = dir;
    }

    public Scenario release(int value) {
        release = value;
        return this;
    }

    public Scenario consumerRelease(int value) {
        consumerRelease = value;
        return this;
    }

    public Scenario platform(String... sources) {
        platform.addAll(List.of(sources));
        return this;
    }

    /** Sources the consumer is compiled against that are not on the checked classpath. */
    public Scenario stub(String... sources) {
        stubs.addAll(List.of(sources));
        return this;
    }

    public Scenario old(String... sources) {
        oldSources.addAll(List.of(sources));
        return this;
    }

    public Scenario newer(String... sources) {
        newSources.addAll(List.of(sources));
        return this;
    }

    /** The same sources in old and new. */
    public Scenario both(String... sources) {
        return old(sources).newer(sources);
    }

    public Scenario consumer(String... sources) {
        consumerSources.addAll(List.of(sources));
        return this;
    }

    public Scenario consumerClass(String internalName, byte[] bytes) {
        consumerClasses.put(internalName + ".class", bytes);
        return this;
    }

    public Scenario oldClass(String internalName, byte[] bytes) {
        oldClasses.put(internalName + ".class", bytes);
        return this;
    }

    public Scenario newClass(String internalName, byte[] bytes) {
        newClasses.put(internalName + ".class", bytes);
        return this;
    }

    /** A library on the checked classpath that old and new target and the consumers compile against. */
    public Scenario dependency(String... sources) {
        dependency.addAll(List.of(sources));
        return this;
    }

    /** A newer version of the dependency that the NEW target compiles against; not on the checked classpath. */
    public Scenario newDependency(String... sources) {
        newDependency.addAll(List.of(sources));
        return this;
    }

    /** Compiles the OLD target against the newer dependency too. */
    public Scenario oldUsesNewDependency() {
        oldUsesNewDependency = true;
        return this;
    }

    public Scenario consumerResource(String name, String content) {
        consumerResources.put(name, content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return this;
    }

    public Scenario newResource(String name, String content) {
        newResources.put(name, content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return this;
    }

    public Scenario withoutPlatformOption() {
        passPlatform = false;
        return this;
    }

    public Scenario options(Consumer<LinkageOptions.Builder> value) {
        options = value;
        return this;
    }

    /** Compiles everything and writes the jars; idempotent. */
    public Scenario build() {
        if (classpathDir != null) {
            return this;
        }
        classpathDir = dir.resolve("classpath");
        final List<Path> base = new ArrayList<>();
        if (!platform.isEmpty()) {
            platformJar = Fixture.writeJar(dir.resolve("platform/platform.jar"),
                    Fixture.compile(release, List.of(), platform));
            base.add(platformJar);
        }
        if (!stubs.isEmpty()) {
            base.add(Fixture.writeJar(dir.resolve("stubs/stubs.jar"), Fixture.compile(release, base, stubs)));
        }
        Path dependencyJar = null;
        if (!dependency.isEmpty()) {
            dependencyJar = Fixture.writeJar(classpathDir.resolve("dependency.jar"),
                    Fixture.compile(release, base, dependency));
        }
        Path newDependencyJar = dependencyJar;
        if (!newDependency.isEmpty()) {
            newDependencyJar = Fixture.writeJar(dir.resolve("newdep/dependency.jar"),
                    Fixture.compile(release, base, newDependency));
        }
        final Map<String, byte[]> oldEntries = new LinkedHashMap<>(Fixture.compile(release,
                with(base, oldUsesNewDependency ? newDependencyJar : dependencyJar), oldSources));
        oldEntries.putAll(oldClasses);
        oldJar = Fixture.writeJar(classpathDir.resolve("target.jar"), oldEntries);
        final Map<String, byte[]> newEntries = new LinkedHashMap<>(Fixture.compile(release,
                with(base, newDependencyJar), newSources));
        newEntries.putAll(newClasses);
        newEntries.putAll(newResources);
        newJar = Fixture.writeJar(dir.resolve("new/target-new.jar"), newEntries);
        final List<Path> consumerClasspath = with(base, dependencyJar);
        consumerClasspath.add(oldJar);
        final Map<String, byte[]> consumerEntries = new LinkedHashMap<>(Fixture.compile(
                consumerRelease > 0 ? consumerRelease : release, consumerClasspath, consumerSources));
        consumerEntries.putAll(consumerClasses);
        consumerEntries.putAll(consumerResources);
        if (!consumerEntries.isEmpty()) {
            Fixture.writeJar(classpathDir.resolve("consumer.jar"), consumerEntries);
        }
        return this;
    }

    private static List<Path> with(List<Path> base, Path extra) {
        final List<Path> result = new ArrayList<>(base);
        if (extra != null) {
            result.add(extra);
        }
        return result;
    }

    public LinkageOptions.Builder baseOptions() {
        build();
        final LinkageOptions.Builder builder = LinkageOptions.builder()
                .newJars(List.of(newJar.toString()))
                .classpath(List.of(classpathDir.toString()));
        if (platformJar != null && passPlatform) {
            builder.platform(List.of(platformJar.toString()));
        }
        options.accept(builder);
        return builder;
    }

    public Report run() {
        return run(baseOptions().build());
    }

    /**
     * Runs the check and, unless the options already use an index, runs it again with the classpath and platform
     * read from an index file built from them, which must give the same report (SPEC §A9 index round-trip).
     */
    public Report run(LinkageOptions linkageOptions) {
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        final Report report = new CheckLinkageErrors(new PrintStream(buffer, true, StandardCharsets.UTF_8))
                .run(linkageOptions);
        log = buffer.toString(StandardCharsets.UTF_8);
        if (linkageOptions.index() == null) {
            assertSameViaIndex(linkageOptions, report);
        }
        return report;
    }

    private void assertSameViaIndex(LinkageOptions linkageOptions, Report expected) {
        final PrintStream quiet = new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8);
        final Path indexFile = dir.resolve("index/run" + ++indexRuns + ".bsindex");
        new IndexBuilder(quiet).run(new IndexBuilder.Options(linkageOptions.classpath(), linkageOptions.platform(),
                linkageOptions.metadata(), linkageOptions.configs(), null, indexFile, null));
        final Report actual = new CheckLinkageErrors(quiet).run(linkageOptions.toBuilder()
                .classpath(List.of()).platform(List.of()).metadata(null).index(indexFile).build());
        assertEquals(expected.findings(), actual.findings(), "findings via the index file");
        assertEquals(expected.counts(), actual.counts(), "counts via the index file");
        assertEquals(expected.inputs(), actual.inputs(), "inputs via the index file");
        assertEquals(expected.label(), actual.label());
        assertEquals(expected.classpathVersion(), actual.classpathVersion());
        assertEquals(expected.missing(), actual.missing());
        assertEquals(expected.platformProvided(), actual.platformProvided());
    }

    /** Findings that aren't pre-existing. */
    public List<Finding> findings() {
        return run().findings().stream().filter(f -> !f.preexisting()).toList();
    }

    public Path classpathDir() {
        return build().classpathDir;
    }

    public Path newJar() {
        return build().newJar;
    }

    public Path oldJar() {
        return build().oldJar;
    }

    public Path platformJar() {
        return build().platformJar;
    }

    public String log() {
        return log;
    }
}
