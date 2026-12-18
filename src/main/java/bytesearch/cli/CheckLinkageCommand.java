package bytesearch.cli;

import bytesearch.analysis.CheckLinkage;
import bytesearch.analysis.LinkageOptions;
import bytesearch.report.FailOn;
import bytesearch.report.JsonRenderer;
import bytesearch.report.MarkdownRenderer;
import bytesearch.report.Renderer;
import bytesearch.report.Report;
import bytesearch.report.TextRenderer;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

@Command(name = "check-linkage", mixinStandardHelpOptions = true,
        description = "Reports references from other artifacts that a change to one artifact newly breaks.")
final class CheckLinkageCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = "--all",
            description = "Check the whole classpath instead of a change; excludes --new, --old and --target.")
    private boolean all;

    @Option(names = "--new", arity = "1..*", paramLabel = "<jar|dir>",
            description = "The changed artifact as built by the change. Required unless --all is given.")
    private List<String> newJars = new ArrayList<>();

    @Option(names = "--old", arity = "1..*", paramLabel = "<jar|dir>",
            description = "The same artifact before the change. Default: the target artifact on the classpath.")
    private List<String> oldJars = new ArrayList<>();

    @Option(names = "--index", paramLabel = "<file>",
            description = "Index file with the other artifacts and platform classes (see the index command).")
    private Path index;

    @Option(names = {"--classpath", "-cp"}, arity = "1..*", paramLabel = "<jar|dir>",
            description = "The other artifacts. A directory is scanned non-recursively, dir/** recursively. "
                    + "With --index, these jars replace index artifacts with the same name.")
    private List<String> classpath = new ArrayList<>();

    @Option(names = "--metadata", paramLabel = "<file>", description = "Metadata file for the --classpath jars.")
    private Path metadata;

    @Option(names = "--config", arity = "1..*", paramLabel = "<file>",
            description = "Config files (bytesearch.json), merged in order.")
    private List<Path> configs = new ArrayList<>();

    @Option(names = "--target", paramLabel = "<name>",
            description = "Artifact name of the changed artifact on the classpath. Auto-detected if omitted.")
    private List<String> targets = new ArrayList<>();

    @Option(names = "--platform", arity = "1..*", paramLabel = "<jar|dir>",
            description = "Classes the runtime provides that aren't part of the classpath.")
    private List<String> platform = new ArrayList<>();

    @Option(names = "--jdk8-rt", paramLabel = "<rt.jar>",
            description = "A Java 8 rt.jar, consulted after the running JVM's classes.")
    private Path jdk8Rt;

    @Option(names = "--ignore-package", paramLabel = "<prefix>",
            description = "Package prefix whose classes are not checked as consumers (e.g. shaded libraries).")
    private List<String> ignorePackages = new ArrayList<>();

    @ArgGroup(exclusive = false, multiplicity = "0..*")
    private List<OutputSpec> outputs = new ArrayList<>();

    @Option(names = "--show-preexisting", description = "Also list breakage that already existed before the change.")
    private boolean showPreexisting;

    @Option(names = "--show-unknown", description = "With --all, also list references that couldn't be decided.")
    private boolean showUnknown;

    @Option(names = "--show-ignored",
            description = "Also list findings ignored by the config file (text and markdown reports).")
    private boolean showIgnored;

    @Option(names = "--show-duplicate", description = "Also list packages defined in more than one artifact.")
    private boolean showDuplicates;

    @Option(names = "--no-outgoing", description = "Skip the check of references from the changed artifact into others.")
    private boolean noOutgoing;

    @Option(names = "--mixins", description = "Also run the Mixin checks.")
    private boolean mixins;

    @Option(names = "--reflection",
            description = "Also check reflective lookups with constant arguments.")
    private boolean reflection;

    @Option(names = "--annotations", description = "Also check annotation uses against the annotation types.")
    private boolean annotations;

    @Option(names = "--markdown-limit", paramLabel = "<chars>", defaultValue = "60000",
            description = "Maximum size of markdown reports. Default: ${DEFAULT-VALUE}.")
    private int markdownLimit;

    @Option(names = "--fail-on", paramLabel = "error|warning|never", defaultValue = "error",
            description = "Lowest severity that makes the exit code 1. Default: ${DEFAULT-VALUE}.")
    private FailOn failOn;

    @Option(names = "--no-log", description = "Don't print the progress (index file summary, parsed jars, timings).")
    private boolean noLog;

    @Override
    public Integer call() {
        final List<OutputSpec> specs = outputs.isEmpty() ? List.of(new OutputSpec()) : outputs;
        final boolean reportOnStdout = specs.stream().anyMatch(output -> output.file == null);
        final PrintWriter log = reportOnStdout || noLog ? spec.commandLine().getErr() : spec.commandLine().getOut();
        final PrintWriter progress = noLog ? new PrintWriter(Writer.nullWriter()) : log;
        final LinkageOptions options = LinkageOptions.builder()
                .all(all)
                .newJars(newJars)
                .oldJars(oldJars)
                .classpath(classpath)
                .index(index)
                .platform(platform)
                .metadata(metadata)
                .configs(configs)
                .targets(targets)
                .jdk8Rt(jdk8Rt)
                .ignorePackages(ignorePackages)
                .showPreexisting(showPreexisting)
                .showUnknown(showUnknown)
                .outgoing(!noOutgoing)
                .mixins(mixins)
                .reflection(reflection)
                .annotations(annotations)
                .showDuplicates(showDuplicates)
                .build();
        final Report report = new CheckLinkage(progress, log).run(options);
        for (final OutputSpec output : specs) {
            final String rendered = output.format.renderer(markdownLimit, showIgnored).render(report);
            if (output.file == null) {
                spec.commandLine().getOut().print(rendered);
                spec.commandLine().getOut().flush();
            } else {
                write(output.file, rendered);
            }
        }
        return failOn.fails(report) ? Main.EXIT_FINDINGS : Main.EXIT_OK;
    }

    private static void write(Path file, String content) {
        try {
            final Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file + ": " + e.getMessage(), e);
        }
    }

    enum Format {
        TEXT,
        JSON,
        MARKDOWN;

        Renderer renderer(int markdownLimit, boolean showIgnored) {
            return switch (this) {
                case TEXT -> new TextRenderer(showIgnored);
                case JSON -> new JsonRenderer();
                case MARKDOWN -> new MarkdownRenderer(markdownLimit, showIgnored);
            };
        }
    }

    static final class OutputSpec {

        @Option(names = "--format", required = true, paramLabel = "text|json|markdown",
                description = "Output format; repeat --format/--output pairs for several reports.")
        private Format format = Format.TEXT;

        @Option(names = "--output", paramLabel = "<file>",
                description = "File for the preceding --format. Default: standard output.")
        private Path file;
    }
}
