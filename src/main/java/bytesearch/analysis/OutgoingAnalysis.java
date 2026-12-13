package bytesearch.analysis;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.Descriptors;
import bytesearch.core.model.Reference;
import bytesearch.core.resolve.Outcome;
import bytesearch.core.world.World;
import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SPEC §A4.4: references from the NEW target into other classpath artifacts that don't resolve against the
 * versions on the classpath, unless the same reference already failed from the OLD target.
 */
public final class OutgoingAnalysis implements Analysis {

    @Override
    public AnalysisResult run(AnalysisContext context) {
        if (context.wholeClasspath() || !context.outgoing()) {
            return AnalysisResult.of(List.of());
        }
        final Set<String> oldFailures = ConcurrentHashMap.newKeySet();
        ReferenceUnits.classes(context.oldTarget(), context).parallelStream().forEach(info ->
                ReferenceUnits.forEach(info, (ref, extras) -> {
                    if (!context.oldEvaluator().evaluate(ref, extras, info, context.oldWorld().newTrace()).ok()) {
                        oldFailures.add(ReferenceUnits.key(ref));
                    }
                }));
        final Set<Artifact> classpath = new HashSet<>(context.consumers());
        final HintFinder hints = new HintFinder(context.newWorld());
        final List<Finding> findings = ReferenceUnits.classes(context.newTarget(), context).parallelStream()
                .flatMap(info -> checkClass(info, context, oldFailures, classpath, hints).stream())
                .toList();
        return AnalysisResult.of(findings);
    }

    private static List<Finding> checkClass(ClassInfo info, AnalysisContext context, Set<String> oldFailures,
                                            Set<Artifact> classpath, HintFinder hints) {
        final List<Finding> findings = new ArrayList<>();
        ReferenceUnits.forEach(info, (ref, extras) -> {
            final Outcome outcome = context.newEvaluator().evaluate(ref, extras, info, context.newWorld().newTrace());
            if (outcome.state() != Outcome.State.BROKEN || oldFailures.contains(ReferenceUnits.key(ref))) {
                return;
            }
            final Artifact dependency = dependencyOf(ref, outcome, context.newWorld(), classpath);
            if (dependency == null) {
                return;
            }
            findings.add(finding(ref, outcome, dependency, context, hints.hint(ref, outcome)));
        });
        return findings;
    }

    /** The classpath artifact the reference's owner (or a supertype on its resolution path) comes from. */
    static Artifact dependencyOf(Reference ref, Outcome outcome, World world, Set<Artifact> classpath) {
        if (outcome.resolvedClass() != null && classpath.contains(outcome.resolvedClass().getArtifact())) {
            return outcome.resolvedClass().getArtifact();
        }
        final String owner = Descriptors.elementClass(ref.owner());
        if (owner == null) {
            return null;
        }
        final ClassInfo ownerInfo = world.find(owner);
        if (ownerInfo == null) {
            final Artifact packageOwner = world.getIndex().classpathArtifactForPackage(owner);
            return packageOwner != null && classpath.contains(packageOwner) ? packageOwner : null;
        }
        final List<ClassInfo> pending = new ArrayList<>(List.of(ownerInfo));
        final Set<String> visited = new HashSet<>();
        while (!pending.isEmpty()) {
            final ClassInfo current = pending.remove(0);
            if (!visited.add(current.getName())) {
                continue;
            }
            if (classpath.contains(current.getArtifact())) {
                return current.getArtifact();
            }
            final List<String> supers = new ArrayList<>(current.getInterfaces());
            if (current.getSuperName() != null) {
                supers.add(0, current.getSuperName());
            }
            for (final String name : supers) {
                final ClassInfo superInfo = world.find(name);
                if (superInfo != null) {
                    pending.add(superInfo);
                }
            }
        }
        return null;
    }

    private static Finding finding(Reference ref, Outcome outcome, Artifact dependency, AnalysisContext context,
                                   String hint) {
        final String version = dependency.getVersion() == null ? "" : " " + dependency.getVersion();
        return FindingFactory.at(ref.fromClass(), ref.fromMethod())
                .consumerArtifact(context.targetName())
                .severity(Severity.ERROR)
                .code(FindingCode.OUTGOING_UNRESOLVED)
                .lines(ref.line() > 0 ? List.of(ref.line()) : List.of())
                .targetArtifact(dependency.getName())
                .targetMember(ref.targetDisplay())
                .expectedRuntimeError(outcome.runtimeError())
                .message(outcome.code() + ": " + outcome.message() + " in " + dependency.getName() + version
                        + " as found on the classpath")
                .hint(hint)
                .via(ref.via().name())
                .build();
    }
}
