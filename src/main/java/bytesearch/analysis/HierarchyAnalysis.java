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
        for (final HierarchyChecker.Problem problem : newChecker.problems(info)) {
            if (!oldKeys.contains(problem.key())) {
                findings.add(finding(info, problem));
                if (problem.code() == FindingCode.ABSTRACT_NOT_IMPLEMENTED) {
                    final String member = problem.targetMember();
                    unimplementedNames.add(member.substring(member.indexOf('.') + 1, member.indexOf(' ')));
                }
            }
        }
        for (final MethodInfo method : info.getMethods()) {
            if (!HierarchyChecker.canOverride(method) || (method.access() & Opcodes.ACC_SYNTHETIC) != 0
                    || unimplementedNames.contains(method.name())) {
                continue;
            }
            final Finding lost = overrideLost(info, method, context, oldChecker, newChecker);
            if (lost != null) {
                findings.add(lost);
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
        final ClassInfo newDeclaring = context.newWorld().find(before.declaring().getName());
        final List<String> otherDescs = new ArrayList<>();
        if (newDeclaring != null) {
            for (final MethodInfo candidate : newDeclaring.getMethods()) {
                if (candidate.name().equals(method.name())) {
                    otherDescs.add(candidate.desc());
                }
            }
        }
        final String hint = otherDescs.isEmpty()
                ? "the method was removed from " + before.declaring().getName()
                : "descriptor changed from " + method.desc() + " to " + String.join(" or ", otherDescs);
        return FindingFactory.at(info, method)
                .severity(Severity.WARNING)
                .code(FindingCode.OVERRIDE_LOST)
                .targetArtifact(FindingFactory.artifactName(before.declaring()))
                .targetMember(before.method().display())
                .message(info.getName() + "." + method.name() + " " + method.desc() + " no longer overrides "
                        + before.method().display())
                .hint(hint)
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
