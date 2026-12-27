package bytesearch.analysis;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.MethodInfo;
import bytesearch.core.resolve.HierarchyChecker;
import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;

/**
 * SPEC §A4.3: problems of consumer classes with their target supertypes. In diff mode only problems the change
 * introduced are reported; in --all mode every problem is.
 */
public final class HierarchyAnalysis implements Analysis {

    @Override
    public AnalysisResult run(AnalysisContext context) {
        final HierarchyChecker newChecker = new HierarchyChecker(context.newEvaluator().getResolver());
        final HierarchyChecker oldChecker = context.wholeClasspath()
                ? null
                : new HierarchyChecker(context.oldEvaluator().getResolver());
        final LongAdder preexisting = new LongAdder();
        final List<Finding> findings = ReferenceUnits.classes(context.consumers(), context).parallelStream()
                .flatMap(info -> (context.wholeClasspath()
                        ? checkAll(info, newChecker)
                        : checkDiff(info, context, oldChecker, newChecker, preexisting)).stream())
                .toList();
        return new AnalysisResult(findings, preexisting.intValue(), 0);
    }

    private static List<Finding> checkAll(ClassInfo info, HierarchyChecker checker) {
        return checker.problems(info).stream().map(problem -> finding(info, problem)).toList();
    }

    private static List<Finding> checkDiff(ClassInfo info, AnalysisContext context, HierarchyChecker oldChecker,
                                           HierarchyChecker newChecker, LongAdder preexisting) {
        final Set<String> targetNames = context.newWorld().getTargetNames();
        if (!oldChecker.hasSupertypeIn(info, targetNames) && !newChecker.hasSupertypeIn(info, targetNames)) {
            return List.of();
        }
        final Set<String> oldKeys = new HashSet<>();
        final List<Finding> findings = new ArrayList<>();
        for (final HierarchyChecker.Problem problem : oldChecker.problems(info)) {
            oldKeys.add(problem.key());
            preexisting.increment();
            if (context.showPreexisting()) {
                findings.add(finding(info, problem).toBuilder().severity(Severity.INFO).preexisting(true).build());
            }
        }
        final Set<String> unimplementedNames = new HashSet<>();
        final Set<MethodInfo> overridingFinal = new HashSet<>();
        for (final HierarchyChecker.Problem problem : newChecker.problems(info)) {
            if (problem.code() == FindingCode.FINAL_METHOD_OVERRIDDEN) {
                overridingFinal.add(problem.consumerMethod());
            }
            if (!oldKeys.contains(problem.key())) {
                findings.add(finding(info, problem));
                if (problem.code() == FindingCode.ABSTRACT_NOT_IMPLEMENTED) {
                    final String member = problem.targetMember();
                    unimplementedNames.add(member.substring(member.indexOf('.') + 1, member.indexOf(' ')));
                }
            }
        }
        for (final MethodInfo method : info.getMethods()) {
            if (!HierarchyChecker.canOverride(method) || (method.access() & Opcodes.ACC_SYNTHETIC) != 0) {
                continue;
            }
            if (!unimplementedNames.contains(method.name())) {
                final Finding lost = overrideLost(info, method, context, oldChecker, newChecker);
                if (lost != null) {
                    findings.add(lost);
                }
            }
            if (!overridingFinal.contains(method)) {
                final Finding gained = overrideGained(info, method, context, oldChecker, newChecker);
                if (gained != null) {
                    findings.add(gained);
                }
            }
        }
        return findings;
    }

    /** A method that overrode a target method in OLD and overrides nothing in NEW (a warning, not a crash). */
    private static Finding overrideLost(ClassInfo info, MethodInfo method, AnalysisContext context,
                                        HierarchyChecker oldChecker, HierarchyChecker newChecker) {
        final HierarchyChecker.Overridden before = oldChecker.findOverridden(info, method);
        if (before == null || before.unknown() || !context.isTargetClass(before.declaring().getName())) {
            return null;
        }
        final HierarchyChecker.Overridden after = newChecker.findOverridden(info, method);
        if (after != null) {
            return null;
        }
        return FindingFactory.at(info, method)
                .severity(Severity.WARNING)
                .code(FindingCode.OVERRIDE_LOST)
                .targetArtifact(FindingFactory.artifactName(before.declaring()))
                .targetMember(before.method().display())
                .message(info.getName() + "." + method.name() + " " + method.desc() + " no longer overrides "
                        + before.method().display())
                .build();
    }

    /** A method that overrode nothing in OLD and overrides a target method in NEW (a warning, not a crash). */
    private static Finding overrideGained(ClassInfo info, MethodInfo method, AnalysisContext context,
                                          HierarchyChecker oldChecker, HierarchyChecker newChecker) {
        final HierarchyChecker.Overridden after = newChecker.findOverridden(info, method);
        if (after == null || after.unknown() || !context.isTargetClass(after.declaring().getName())) {
            return null;
        }
        if (oldChecker.findOverridden(info, method) != null) {
            return null;
        }
        return FindingFactory.at(info, method)
                .severity(Severity.WARNING)
                .code(FindingCode.OVERRIDE_GAINED)
                .targetArtifact(FindingFactory.artifactName(after.declaring()))
                .targetMember(after.method().display())
                .message(info.getName() + "." + method.name() + " " + method.desc() + " now overrides "
                        + after.method().display())
                .build();
    }

    private static Finding finding(ClassInfo info, HierarchyChecker.Problem problem) {
        return FindingFactory.at(info, problem.consumerMethod())
                .severity(Severity.ERROR)
                .code(problem.code())
                .targetArtifact(FindingFactory.artifactName(problem.declaring()))
                .targetMember(problem.targetMember())
                .expectedRuntimeError(problem.runtimeError())
                .message(problem.message())
                .build();
    }
}
