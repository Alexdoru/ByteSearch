package bytesearch.analysis;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.resolve.Resolution;
import bytesearch.core.resolve.Resolver;
import bytesearch.core.world.World;
import bytesearch.mixin.MemberSelector;
import bytesearch.mixin.MixinChecker;
import bytesearch.mixin.MixinExtractor;
import bytesearch.mixin.MixinInfo;
import bytesearch.mixin.MixinProblem;
import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;

/**
 * SPEC §A4.5, only with --mixins: consumer mixins into the target (diff), the target's own mixins into other
 * artifacts (part of the outgoing check), or every mixin of the classpath (--all).
 */
public final class MixinAnalysis implements Analysis {

    @Override
    public AnalysisResult run(AnalysisContext context) {
        if (!context.mixins()) {
            return AnalysisResult.of(List.of());
        }
        final MixinChecker newChecker = new MixinChecker(context.newWorld());
        if (context.wholeClasspath()) {
            final LongAdder unknown = new LongAdder();
            final List<Finding> findings = ReferenceUnits.classes(context.consumers(), context).parallelStream()
                    .flatMap(info -> checkAll(info, context, newChecker, unknown).stream())
                    .toList();
            return new AnalysisResult(findings, 0, unknown.intValue());
        }
        final MixinChecker oldChecker = new MixinChecker(context.oldWorld());
        final LongAdder preexisting = new LongAdder();
        final List<Finding> findings = new ArrayList<>(ReferenceUnits.classes(context.consumers(), context)
                .parallelStream()
                .flatMap(info -> checkConsumer(info, context, oldChecker, newChecker, preexisting).stream())
                .toList());
        if (context.outgoing()) {
            findings.addAll(ReferenceUnits.classes(context.newTarget(), context).parallelStream()
                    .flatMap(info -> checkOutgoing(info, context, oldChecker, newChecker).stream())
                    .toList());
        }
        return new AnalysisResult(findings, preexisting.intValue(), 0);
    }

    private static List<Finding> checkAll(ClassInfo info, AnalysisContext context, MixinChecker checker,
                                          LongAdder unknown) {
        final MixinInfo mixin = MixinExtractor.extract(info);
        if (mixin == null) {
            return List.of();
        }
        final List<Finding> findings = new ArrayList<>();
        for (final String target : mixin.targets()) {
            final MixinChecker.Result result = checker.check(mixin, target);
            if (result.targetUnknown()) {
                unknown.increment();
                if (context.showUnknown()) {
                    findings.add(FindingFactory.at(info, null)
                            .severity(Severity.INFO)
                            .code(FindingCode.PLATFORM_UNKNOWN)
                            .targetMember(target)
                            .message("Mixin target class " + target + " isn't on the classpath or platform")
                            .build());
                }
                continue;
            }
            result.problems().forEach(problem -> findings.add(finding(info, problem, context, context.newWorld(),
                    target, null)));
            for (final MixinChecker.AtReference at : result.atReferences()) {
                final Resolution resolution = resolve(context.newEvaluator().getResolver(), at);
                if (resolution instanceof Resolution.Failed failed) {
                    findings.add(atFinding(info, at, failed, Severity.ERROR, context, null));
                } else if (resolution instanceof Resolution.Unknown) {
                    unknown.increment();
                }
            }
        }
        return findings;
    }

    private static List<Finding> checkConsumer(ClassInfo info, AnalysisContext context, MixinChecker oldChecker,
                                               MixinChecker newChecker, LongAdder preexisting) {
        final MixinInfo mixin = MixinExtractor.extract(info);
        if (mixin == null) {
            return List.of();
        }
        final List<Finding> findings = new ArrayList<>();
        for (final String target : mixin.targets()) {
            if (!context.isTargetClass(target)) {
                continue;
            }
            final MixinChecker.Result before = oldChecker.check(mixin, target);
            final MixinChecker.Result after = newChecker.check(mixin, target);
            for (final MixinProblem problem : before.problems()) {
                if (problem.code() != FindingCode.MIXIN_SELECTOR_INVALID) {
                    preexisting.increment();
                    if (context.showPreexisting()) {
                        findings.add(finding(info, problem, context, context.oldWorld(), target, null).toBuilder()
                                .severity(Severity.INFO).preexisting(true).build());
                    }
                }
            }
            findings.addAll(newProblems(info, before, after, context, target, null));
            for (final MixinChecker.AtReference at : after.atReferences()) {
                if (!context.isTargetClass(at.selector().getOwner())) {
                    continue;
                }
                final Resolution old = resolve(context.oldEvaluator().getResolver(), at);
                final Resolution now = resolve(context.newEvaluator().getResolver(), at);
                if (old instanceof Resolution.Resolved && !(now instanceof Resolution.Resolved)) {
                    findings.add(atFinding(info, at, now,
                            now instanceof Resolution.Failed ? Severity.ERROR : Severity.WARNING, context, null));
                }
            }
        }
        return findings;
    }

    /** The target's own mixins into other artifacts: their targets and members must exist on the classpath. */
    private static List<Finding> checkOutgoing(ClassInfo info, AnalysisContext context, MixinChecker oldChecker,
                                               MixinChecker newChecker) {
        final MixinInfo mixin = MixinExtractor.extract(info);
        if (mixin == null) {
            return List.of();
        }
        final ClassInfo oldClass = context.oldWorld().find(info.getName());
        final MixinInfo oldMixin = oldClass != null && context.oldTarget().contains(oldClass.getArtifact())
                ? MixinExtractor.extract(oldClass)
                : null;
        final List<Finding> findings = new ArrayList<>();
        for (final String target : mixin.targets()) {
            if (context.isTargetClass(target)) {
                continue;
            }
            final MixinChecker.Result after = newChecker.check(mixin, target);
            if (after.targetUnknown()) {
                continue;
            }
            final MixinChecker.Result before = oldMixin != null && oldMixin.targets().contains(target)
                    ? oldChecker.check(oldMixin, target)
                    : new MixinChecker.Result(List.of(), false, List.of());
            findings.addAll(newProblems(info, before, after, context, target, context.targetName()));
            final Set<String> oldAtFailures = new HashSet<>();
            for (final MixinChecker.AtReference at : before.atReferences()) {
                if (!(resolve(context.oldEvaluator().getResolver(), at) instanceof Resolution.Resolved)) {
                    oldAtFailures.add(at.selector().toString());
                }
            }
            for (final MixinChecker.AtReference at : after.atReferences()) {
                final Resolution now = resolve(context.newEvaluator().getResolver(), at);
                if (now instanceof Resolution.Failed && !oldAtFailures.contains(at.selector().toString())) {
                    findings.add(atFinding(info, at, now, Severity.ERROR, context, context.targetName()));
                }
            }
        }
        return findings;
    }

    private static List<Finding> newProblems(ClassInfo info, MixinChecker.Result before, MixinChecker.Result after,
                                             AnalysisContext context, String target, String consumerArtifact) {
        final Set<String> oldKeys = new HashSet<>();
        before.problems().forEach(problem -> oldKeys.add(problem.key()));
        final List<Finding> findings = new ArrayList<>();
        for (final MixinProblem problem : after.problems()) {
            if (!oldKeys.contains(problem.key()) || problem.code() == FindingCode.MIXIN_SELECTOR_INVALID) {
                findings.add(finding(info, problem, context, context.newWorld(), target, consumerArtifact));
            }
        }
        return findings;
    }

    private static Finding finding(ClassInfo info, MixinProblem problem, AnalysisContext context, World world,
                                   String target, String consumerArtifact) {
        final Severity severity = problem.code() == FindingCode.MIXIN_SELECTOR_INVALID
                ? Severity.INFO
                : problem.soft() ? Severity.WARNING : Severity.ERROR;
        final ClassInfo targetClass = world.find(target);
        final Finding.Builder builder = FindingFactory.at(info, problem.mixinMember())
                .severity(severity)
                .code(problem.code())
                .targetArtifact(targetClass != null ? FindingFactory.artifactName(targetClass) : context.targetName())
                .targetMember(problem.targetMember())
                .expectedRuntimeError(problem.runtimeError())
                .message(problem.message() + " (mixin " + context.mixinRegistry().describe(info.getName()) + ")");
        if (consumerArtifact != null) {
            builder.consumerArtifact(consumerArtifact);
        }
        return builder.build();
    }

    private static Finding atFinding(ClassInfo info, MixinChecker.AtReference at, Resolution resolution,
                                     Severity severity, AnalysisContext context, String consumerArtifact) {
        final MemberSelector selector = at.selector();
        final String member = selector.getOwner() + "." + selector.getName() + " " + selector.getDesc();
        final FindingCode code;
        final String what;
        if (resolution instanceof Resolution.Failed failed
                && failed.kind() == Resolution.FailureKind.MISSING_CLASS) {
            code = FindingCode.MISSING_CLASS;
            what = "class " + failed.subject();
        } else if (resolution instanceof Resolution.Unknown unknown) {
            code = FindingCode.PLATFORM_UNKNOWN;
            what = (at.field() ? "field " : "method ") + member + " (the lookup reached " + unknown.missingClass()
                    + ", which isn't on the classpath or platform)";
        } else {
            code = at.field() ? FindingCode.MISSING_FIELD : FindingCode.MISSING_METHOD;
            what = (at.field() ? "field " : "method ") + member;
        }
        final Finding.Builder builder = FindingFactory.at(info, at.mixinMethod())
                .severity(severity)
                .code(code)
                .targetArtifact(FindingFactory.ownerArtifact(context.oldWorld() != null
                        ? context.oldWorld() : context.newWorld(), selector.getOwner()))
                .targetMember(member)
                .expectedRuntimeError(severity == Severity.ERROR ? MixinChecker.INVALID_INJECTION : null)
                .message(at.atText() + " target " + what + " not found (mixin "
                        + context.mixinRegistry().describe(info.getName()) + ")");
        if (consumerArtifact != null) {
            builder.consumerArtifact(consumerArtifact);
        }
        return builder.build();
    }

    private static Resolution resolve(Resolver resolver, MixinChecker.AtReference at) {
        final MemberSelector selector = at.selector();
        final World world = resolver.getWorld();
        if (at.field()) {
            return resolver.resolveField(selector.getOwner(), selector.getName(), selector.getDesc(), world.newTrace());
        }
        final ClassInfo owner = world.find(selector.getOwner());
        return owner != null && owner.isInterface()
                ? resolver.resolveInterfaceMethod(selector.getOwner(), selector.getName(), selector.getDesc(),
                world.newTrace())
                : resolver.resolveMethod(selector.getOwner(), selector.getName(), selector.getDesc(), world.newTrace());
    }
}
