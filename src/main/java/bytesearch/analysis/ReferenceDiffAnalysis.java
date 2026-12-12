package bytesearch.analysis;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.RefRole;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.core.resolve.Outcome;
import bytesearch.core.resolve.ReferenceEvaluator;
import bytesearch.core.world.Trace;
import bytesearch.report.Finding;
import bytesearch.report.Severity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

/**
 * SPEC §A4.2: evaluates every reference of every consumer class in the OLD and NEW worlds and reports what the
 * change newly broke.
 */
public final class ReferenceDiffAnalysis implements Analysis {

    @Override
    public AnalysisResult run(AnalysisContext context) {
        final ReferenceEvaluator oldEvaluator = new ReferenceEvaluator(context.oldWorld());
        final ReferenceEvaluator newEvaluator = new ReferenceEvaluator(context.newWorld());
        final HintFinder hints = new HintFinder(context.newWorld());
        final LongAdder preexisting = new LongAdder();
        final List<ClassInfo> consumers = new ArrayList<>();
        for (final Artifact artifact : context.consumers()) {
            for (final ClassInfo info : artifact.classes()) {
                if (!context.isIgnored(info.getName())) {
                    consumers.add(info);
                }
            }
        }
        final List<Finding> findings = consumers.parallelStream()
                .flatMap(consumer -> checkClass(consumer, context, oldEvaluator, newEvaluator, hints, preexisting)
                        .stream())
                .toList();
        return new AnalysisResult(findings, preexisting.intValue());
    }

    private static List<Finding> checkClass(ClassInfo consumer, AnalysisContext context,
                                            ReferenceEvaluator oldEvaluator, ReferenceEvaluator newEvaluator,
                                            HintFinder hints, LongAdder preexisting) {
        final List<Finding> findings = new ArrayList<>();
        final List<Reference> refs = consumer.references();
        for (int i = 0; i < refs.size(); i++) {
            final Reference ref = refs.get(i);
            if (ref.kind() == ReferenceKind.STRING_CONSTANT
                    || ref.role() == RefRole.LAMBDA_BRIDGE || ref.role() == RefRole.LAMBDA_MARKER) {
                continue;
            }
            final List<Reference> extras = ref.role() == RefRole.LAMBDA_SAM ? lambdaExtras(refs, i) : List.of();
            final Trace oldTrace = context.oldWorld().newTrace();
            final Outcome oldOutcome = oldEvaluator.evaluate(ref, extras, consumer, oldTrace);
            if (!oldOutcome.ok()) {
                preexisting.increment();
                if (context.showPreexisting()) {
                    findings.add(finding(ref, oldOutcome, Severity.INFO, true, context.targetName(), null));
                }
                continue;
            }
            if (context.skipUntouched() && !oldTrace.touched()) {
                continue;
            }
            final Outcome newOutcome = newEvaluator.evaluate(ref, extras, consumer, context.newWorld().newTrace());
            if (newOutcome.ok()) {
                continue;
            }
            final Severity severity = newOutcome.state() == Outcome.State.UNKNOWN ? Severity.WARNING : Severity.ERROR;
            final String targetArtifact = oldOutcome.resolvedClass() != null
                    ? oldOutcome.resolvedClass().getArtifact().getName()
                    : context.targetName();
            findings.add(finding(ref, newOutcome, severity, false, targetArtifact, hints.hint(ref, newOutcome)));
        }
        return findings;
    }

    private static List<Reference> lambdaExtras(List<Reference> refs, int samIndex) {
        final List<Reference> extras = new ArrayList<>();
        for (int j = samIndex + 1; j < refs.size(); j++) {
            final Reference next = refs.get(j);
            if (next.fromMethod() != refs.get(samIndex).fromMethod()
                    || next.role() != RefRole.LAMBDA_BRIDGE && next.role() != RefRole.LAMBDA_MARKER) {
                break;
            }
            extras.add(next);
        }
        return extras;
    }

    private static Finding finding(Reference ref, Outcome outcome, Severity severity, boolean preexisting,
                                   String targetArtifact, String hint) {
        final ClassInfo consumer = ref.fromClass();
        final Artifact artifact = consumer.getArtifact();
        final String method = ref.fromMethod() == null ? null : ref.fromMethod().name() + ref.fromMethod().desc();
        return new Finding(severity, outcome.code(), preexisting, artifact.getName(), artifact.getVersion(),
                consumer.getName(), method, ref.line() > 0 ? List.of(ref.line()) : List.of(), consumer.getSourceFile(),
                null, targetArtifact, ref.targetDisplay(), outcome.runtimeError(), outcome.message(), hint,
                ref.via().name());
    }
}
