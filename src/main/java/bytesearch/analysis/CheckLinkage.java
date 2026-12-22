package bytesearch.analysis;

import bytesearch.ToolInfo;
import bytesearch.config.Config;
import bytesearch.config.ConfigLoader;
import bytesearch.config.FindingPolicy;
import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.load.JarInputs;
import bytesearch.core.load.JdkClassSource;
import bytesearch.core.load.ReflectionApis;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.resolve.ReferenceEvaluator;
import bytesearch.core.world.ClassIndex;
import bytesearch.core.world.World;
import bytesearch.index.IndexHeader;
import bytesearch.index.IndexSummaryPrinter;
import bytesearch.metadata.MetadataFile;
import bytesearch.metadata.MetadataLoader;
import bytesearch.report.Finding;
import bytesearch.report.FindingDeduplicator;
import bytesearch.report.FindingGroups;
import bytesearch.report.Report;
import bytesearch.report.Severity;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Runs {@code check-linkage}: loads the inputs, builds the OLD and NEW worlds (or the one world of --all)
 * and runs the analyses.
 */
public final class CheckLinkage {

    private static final int DUPLICATE_PACKAGE_STATS_LIMIT = 20;

    private final PrintWriter progress;
    private final PrintWriter log;

    /**
     * @param progress receives the index summary, the parsed jars and the timings per phase
     * @param log      receives warnings and the --show-duplicate output
     */
    public CheckLinkage(PrintWriter progress, PrintWriter log) {
        this.progress = progress;
        this.log = log;
    }

    public Report run(LinkageOptions options) {
        final long start = System.nanoTime();
        final Map<String, Long> timings = new LinkedHashMap<>();
        validate(options);
        final Diagnostics diagnostics = new Diagnostics();
        final MetadataFile metadata = options.metadata() == null
                ? MetadataFile.EMPTY
                : MetadataLoader.read(options.metadata());
        final Config config = ConfigLoader.load(options.configs());
        final ArtifactLoader loader = new ArtifactLoader(diagnostics,
                ReflectionApis.withCustom(config.reflectionApis()));

        long phase = System.nanoTime();
        final ClasspathSources.Loaded sources = ClasspathSources.load(options.classpath(), options.platform(),
                options.index(), metadata, options.reflection() ? config.reflectionApis() : List.of(), loader,
                diagnostics);
        final List<Artifact> classpathTops = sources.classpath();
        final List<Artifact> newTops = loader.loadAll(JarInputs.expand(options.newJars()));
        final List<Artifact> oldTops = loader.loadAll(JarInputs.expand(options.oldJars()));
        final Artifact rtJar = options.jdk8Rt() == null ? null : loader.load(options.jdk8Rt());
        timings.put("load", millisSince(phase));
        if (sources.indexSummary() != null) {
            IndexSummaryPrinter.print(progress, options.index(), sources.indexSummary());
        }
        logParsedJars(newTops, oldTops, sources, rtJar);

        final List<Artifact> classpathAll = TargetDetector.flatten(classpathTops);
        final List<Artifact> platformAll = TargetDetector.flatten(sources.platform());

        phase = System.nanoTime();
        final List<Artifact> removed = options.all()
                ? List.of()
                : TargetDetector.detect(newTops, classpathTops, options.targets());
        final List<Artifact> oldAll = options.all() || !oldTops.isEmpty() ? TargetDetector.flatten(oldTops) : removed;
        if (!options.all() && oldAll.isEmpty()) {
            throw new UsageException("No --old given and no target artifact found on the classpath");
        }
        final List<Artifact> newAll = TargetDetector.flatten(newTops);
        final Set<Artifact> removedSet = new HashSet<>(removed);
        final List<Artifact> consumers = classpathAll.stream().filter(a -> !removedSet.contains(a)).toList();
        final ClassIndex index = new ClassIndex(platformAll, consumers);
        final JdkClassSource jdk = new JdkClassSource(rtJar);
        final Set<String> targetNames = new HashSet<>();
        oldAll.forEach(a -> a.classes().forEach(c -> targetNames.add(c.getName())));
        newAll.forEach(a -> a.classes().forEach(c -> targetNames.add(c.getName())));
        final World oldWorld = options.all() ? null : new World("OLD", oldAll, index, jdk, targetNames,
                name -> targetNames.contains(name) || index.isClasspathPackage(name));
        final World newWorld = new World(options.all() ? "CLASSPATH" : "NEW", newAll, index, jdk, targetNames,
                name -> targetNames.contains(name) || index.isClasspathPackage(name));
        timings.put("index", millisSince(phase));

        if (options.showDuplicates()) {
            logDuplicatePackages(index);
        }

        phase = System.nanoTime();
        final List<String> ignorePackages = Stream.concat(options.ignorePackages().stream(),
                config.ignorePackages().stream()).map(p -> p.replace('.', '/')).toList();
        final String targetName = options.all() ? null
                : removed.isEmpty() ? newTops.get(0).getName() : removed.get(0).getName();
        final AnalysisContext context = new AnalysisContext(options.all(), oldWorld, newWorld,
                oldWorld == null ? null : new ReferenceEvaluator(oldWorld), new ReferenceEvaluator(newWorld),
                consumers, oldAll, newAll, ignorePackages, targetName, options.showPreexisting(),
                options.showUnknown(), options.skipUntouched(), options.outgoing(), options.mixins(),
                options.reflection(), options.annotations());
        final List<Analysis> analyses = options.all()
                ? List.of(new WholeClasspathReferenceAnalysis(), new HierarchyAnalysis(), new MixinAnalysis(),
                new ReflectionAnalysis(), new AnnotationAnalysis())
                : List.of(new ReferenceDiffAnalysis(), new HierarchyAnalysis(), new OutgoingAnalysis(),
                new MixinAnalysis(), new ReflectionAnalysis(), new AnnotationAnalysis());
        final List<Finding> rawFindings = new ArrayList<>();
        int preexisting = 0;
        int unknown = 0;
        for (final Analysis analysis : analyses) {
            final AnalysisResult result = analysis.run(context);
            rawFindings.addAll(result.findings());
            preexisting += result.preexisting();
            unknown += result.unknown();
        }
        final List<Artifact> linkArtifacts = new ArrayList<>(consumers);
        linkArtifacts.addAll(newAll);
        final List<Finding> findings = new FindingPolicy(config).apply(FindingDeduplicator.deduplicate(rawFindings))
                .stream()
                .map(f -> f.toBuilder().sourceUrl(SourceLinks.link(f, linkArtifacts)).build())
                .sorted(FindingDeduplicator.ORDER)
                .toList();
        timings.put("analysis", millisSince(phase));
        timings.put("total", millisSince(start));

        timings.forEach((name, ms) -> progress.println("[timing] " + name + ": " + ms + " ms"));
        progress.flush();
        for (final String warning : diagnostics.warnings()) {
            log.println("warning: " + warning);
        }
        log.flush();
        return report(options, metadata, sources.index(), timings, findings, preexisting, unknown, diagnostics,
                newAll, oldAll, consumers, platformAll, rtJar);
    }

    private static void validate(LinkageOptions options) {
        if (options.classpath().isEmpty() && options.index() == null) {
            throw new UsageException("--classpath or --index is required");
        }
        if (options.all()) {
            if (!options.newJars().isEmpty() || !options.oldJars().isEmpty() || !options.targets().isEmpty()) {
                throw new UsageException("--all can't be combined with --new, --old or --target");
            }
        } else if (options.newJars().isEmpty()) {
            throw new UsageException("--new is required (or --all to check the whole classpath)");
        }
    }

    private static Report report(LinkageOptions options, MetadataFile metadata, IndexHeader index,
                                 Map<String, Long> timings, List<Finding> findings, int preexisting, int unknown,
                                 Diagnostics diagnostics, List<Artifact> newAll, List<Artifact> oldAll,
                                 List<Artifact> consumers, List<Artifact> platformAll, Artifact rtJar) {
        final List<Report.Input> inputs = new ArrayList<>();
        addInputs(inputs, "TARGET_NEW", newAll);
        addInputs(inputs, "TARGET_OLD", oldAll);
        addInputs(inputs, "CLASSPATH", consumers);
        addInputs(inputs, "PLATFORM", platformAll);
        if (rtJar != null) {
            addInputs(inputs, "JDK8_RT", List.of(rtJar));
        }
        final List<MetadataFile.Missing> allMissing = new ArrayList<>();
        if (index != null) {
            allMissing.addAll(index.missing());
        }
        allMissing.addAll(metadata.missingOrEmpty());
        final List<Report.MissingArtifact> missing = allMissing.stream()
                .map(m -> new Report.MissingArtifact(m.name(), m.version(), m.reason()))
                .distinct()
                .toList();
        final boolean fromMetadata = index == null || metadata.label() != null || metadata.version() != null;
        final Report.Counts counts = new Report.Counts(
                count(findings, Severity.ERROR), count(findings, Severity.WARNING), count(findings, Severity.INFO),
                preexisting, unknown, FindingGroups.count(findings, Finding::ignored));
        final Report.IndexFile indexFile = index == null ? null : new Report.IndexFile(
                options.index().getFileName().toString(), index.formatVersion(), index.toolVersion(), index.created());
        return new Report("bytesearch", ToolInfo.version(), "check-linkage", options.all() ? "all" : "diff",
                fromMetadata ? metadata.label() : index.label(), fromMetadata ? metadata.version() : index.version(),
                !platformAll.isEmpty(), indexFile, inputs, missing, timings, counts, findings,
                diagnostics.warnings());
    }

    private static void addInputs(List<Report.Input> inputs, String role, List<Artifact> artifacts) {
        for (final Artifact a : artifacts) {
            inputs.add(new Report.Input(role, a.getName(), a.getVersion(), a.getFileName(), a.getOrigin(),
                    a.getSha256(), a.getSourceUrlTemplate(), a.getAttributes()));
        }
    }

    private static int count(List<Finding> findings, Severity severity) {
        return FindingGroups.count(findings, f -> f.severity() == severity && f.counts());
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

    private void logParsedJars(List<Artifact> newTops, List<Artifact> oldTops, ClasspathSources.Loaded sources,
                               Artifact rtJar) {
        progress.println();
        progress.println("Parsed jars:");
        progress.printf(Locale.ROOT, "%-10s %8s  %s%n", "ROLE", "CLASSES", "ARTIFACT");
        logArtifacts("target-new", newTops);
        logArtifacts("target-old", oldTops);
        logArtifacts("classpath", sources.classpathJars());
        logArtifacts("platform", sources.platformJars());
        if (rtJar != null) {
            logArtifacts("jdk8-rt", List.of(rtJar));
        }
        progress.flush();
    }

    private void logArtifacts(String role, List<Artifact> tops) {
        for (final Artifact artifact : TargetDetector.flatten(tops)) {
            progress.printf(Locale.ROOT, "%-10s %8d  %s%s  [%s]%n", role, artifact.classes().size(), artifact.getName(),
                    artifact.getVersion() == null ? "" : " " + artifact.getVersion(), artifact.getOrigin());
        }
    }

    private static long millisSince(long nanos) {
        return (System.nanoTime() - nanos) / 1_000_000;
    }
}
