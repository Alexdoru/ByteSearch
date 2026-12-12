package bytesearch.analysis;

import bytesearch.ToolInfo;
import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.load.JarInputs;
import bytesearch.core.load.JdkClassSource;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.world.ClassIndex;
import bytesearch.core.world.World;
import bytesearch.metadata.MetadataFile;
import bytesearch.metadata.MetadataLoader;
import bytesearch.report.Finding;
import bytesearch.report.FindingDeduplicator;
import bytesearch.report.Report;
import bytesearch.report.Severity;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Runs {@code check-linkage-errors}: loads the inputs, builds the OLD and NEW worlds and runs the analyses. */
public final class CheckLinkageErrors {

    private static final int DUPLICATE_PACKAGE_STATS_LIMIT = 20;

    private final PrintStream log;

    /** @param log receives warnings and --verbose output */
    public CheckLinkageErrors(PrintStream log) {
        this.log = log;
    }

    public Report run(LinkageOptions options) {
        final long start = System.nanoTime();
        final Map<String, Long> timings = new LinkedHashMap<>();
        if (options.newJars().isEmpty()) {
            throw new UsageException("--new is required");
        }
        if (options.classpath().isEmpty()) {
            throw new UsageException("--classpath is required");
        }
        final Diagnostics diagnostics = new Diagnostics();
        final ArtifactLoader loader = new ArtifactLoader(diagnostics);
        final MetadataFile metadata = options.metadata() == null
                ? MetadataFile.EMPTY
                : MetadataLoader.read(options.metadata());

        long phase = System.nanoTime();
        final List<Artifact> classpathTops = loader.loadAll(JarInputs.expand(options.classpath()));
        final List<Artifact> platformTops = loader.loadAll(JarInputs.expand(options.platform()));
        final List<Artifact> newTops = loader.loadAll(JarInputs.expand(options.newJars()));
        final List<Artifact> oldTops = loader.loadAll(JarInputs.expand(options.oldJars()));
        final Artifact rtJar = options.jdk8Rt() == null ? null : loader.load(options.jdk8Rt());
        timings.put("load", millisSince(phase));

        final List<Artifact> classpathAll = TargetDetector.flatten(classpathTops);
        MetadataLoader.apply(metadata, classpathAll, diagnostics);

        phase = System.nanoTime();
        final List<Artifact> removed = TargetDetector.detect(newTops, classpathTops, options.targets());
        final List<Artifact> oldAll = oldTops.isEmpty() ? removed : TargetDetector.flatten(oldTops);
        if (oldAll.isEmpty()) {
            throw new UsageException("No --old given and no target artifact found on the classpath");
        }
        final List<Artifact> newAll = TargetDetector.flatten(newTops);
        final String targetName = removed.isEmpty() ? newTops.get(0).getName() : removed.get(0).getName();
        final Set<Artifact> removedSet = new HashSet<>(removed);
        final List<Artifact> consumers = classpathAll.stream().filter(a -> !removedSet.contains(a)).toList();

        final ClassIndex index = new ClassIndex(TargetDetector.flatten(platformTops), consumers);
        final JdkClassSource jdk = new JdkClassSource(rtJar);
        final Set<String> targetNames = new HashSet<>();
        oldAll.forEach(a -> a.classes().forEach(c -> targetNames.add(c.getName())));
        newAll.forEach(a -> a.classes().forEach(c -> targetNames.add(c.getName())));
        final World oldWorld = new World("OLD", oldAll, index, jdk, targetNames);
        final World newWorld = new World("NEW", newAll, index, jdk, targetNames);
        timings.put("index", millisSince(phase));

        if (options.verbose()) {
            logDuplicatePackages(index);
        }

        phase = System.nanoTime();
        final AnalysisContext context = new AnalysisContext(oldWorld, newWorld, consumers,
                normalizePackages(options.ignorePackages()), targetName, options.showPreexisting(),
                options.skipUntouched());
        final List<Finding> rawFindings = new ArrayList<>();
        int preexisting = 0;
        for (final Analysis analysis : List.<Analysis>of(new ReferenceDiffAnalysis())) {
            final AnalysisResult result = analysis.run(context);
            rawFindings.addAll(result.findings());
            preexisting += result.preexisting();
        }
        final List<Finding> findings = FindingDeduplicator.deduplicate(rawFindings).stream()
                .map(f -> f.withSourceUrl(SourceLinks.link(f, consumers)))
                .toList();
        timings.put("analysis", millisSince(phase));
        timings.put("total", millisSince(start));

        if (options.verbose()) {
            timings.forEach((name, ms) -> log.println("[timing] " + name + ": " + ms + " ms"));
        }
        for (final String warning : diagnostics.warnings()) {
            log.println("warning: " + warning);
        }

        final List<Report.Input> inputs = new ArrayList<>();
        addInputs(inputs, "TARGET_NEW", newAll);
        addInputs(inputs, "TARGET_OLD", oldAll);
        addInputs(inputs, "CLASSPATH", consumers);
        addInputs(inputs, "PLATFORM", TargetDetector.flatten(platformTops));
        if (rtJar != null) {
            addInputs(inputs, "JDK8_RT", List.of(rtJar));
        }
        final List<Report.MissingArtifact> missing = metadata.missing().stream()
                .map(m -> new Report.MissingArtifact(m.name(), m.version(), m.reason()))
                .toList();
        final Report.Counts counts = new Report.Counts(
                count(findings, Severity.ERROR), count(findings, Severity.WARNING), count(findings, Severity.INFO),
                preexisting);
        return new Report("bytesearch", ToolInfo.version(), "check-linkage-errors", metadata.label(),
                metadata.version(), !platformTops.isEmpty(), inputs, missing, timings, counts, findings,
                diagnostics.warnings());
    }

    private static void addInputs(List<Report.Input> inputs, String role, List<Artifact> artifacts) {
        for (final Artifact a : artifacts) {
            inputs.add(new Report.Input(role, a.getName(), a.getVersion(), a.getFileName(), a.getOrigin(),
                    a.getSha256(), a.getSourceUrlTemplate(), a.getAttributes()));
        }
    }

    private static int count(List<Finding> findings, Severity severity) {
        return (int) findings.stream().filter(f -> f.severity() == severity && !f.preexisting()).count();
    }

    private static List<String> normalizePackages(List<String> packages) {
        return packages.stream().map(p -> p.replace('.', '/')).toList();
    }

    /** Statistics to help choose --ignore-package values: packages defined by more than one artifact. */
    private void logDuplicatePackages(ClassIndex index) {
        final Map<String, Set<String>> artifactsByPackage = new TreeMap<>();
        index.duplicates().forEach((name, definitions) -> {
            for (final ClassInfo definition : definitions) {
                artifactsByPackage.computeIfAbsent(definition.packageName(), k -> new TreeSet<>())
                        .add(definition.getArtifact().getName());
            }
        });
        if (artifactsByPackage.isEmpty()) {
            return;
        }
        log.println("[duplicates] packages with classes defined in several artifacts:");
        artifactsByPackage.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, Set<String>> e) -> -e.getValue().size())
                        .thenComparing(Map.Entry::getKey))
                .limit(DUPLICATE_PACKAGE_STATS_LIMIT)
                .forEach(e -> log.println("[duplicates]   " + e.getKey() + "/ in " + e.getValue().size()
                        + " artifacts: " + String.join(", ", e.getValue())));
    }

    private static long millisSince(long nanos) {
        return (System.nanoTime() - nanos) / 1_000_000;
    }
}
