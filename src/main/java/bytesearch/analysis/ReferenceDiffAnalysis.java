package bytesearch.analysis;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.resolve.Outcome;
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
        final HintFinder hints = new HintFinder(context.newWorld());
        final LongAdder preexisting = new LongAdder();
        final List<Finding> findings = ReferenceUnits.classes(context.consumers(), context).parallelStream()
                .flatMap(consumer -> checkClass(consumer, context, hints, preexisting).stream())
                .toList();
        return new AnalysisResult(findings, preexisting.intValue(), 0);
    }

    private static List<Finding> checkClass(ClassInfo consumer, AnalysisContext context, HintFinder hints,
                                            LongAdder preexisting) {
        final List<Finding> findings = new ArrayList<>();
        ReferenceUnits.forEach(consumer, (ref, extras) -> {
            final Trace oldTrace = context.oldWorld().newTrace();
            final Outcome oldOutcome = context.oldEvaluator().evaluate(ref, extras, consumer, oldTrace);
            if (!oldOutcome.ok()) {
                preexisting.increment();
                if (context.showPreexisting()) {
                    findings.add(FindingFactory.reference(ref, oldOutcome, Severity.INFO, true,
                            context.targetName(), null));
                }
                return;
            }
            if (context.skipUntouched() && !oldTrace.touched()) {
                return;
            }
            final Outcome newOutcome = context.newEvaluator().evaluate(ref, extras, consumer,
                    context.newWorld().newTrace());
            if (newOutcome.ok()) {
                return;
            }
            final Severity severity = newOutcome.state() == Outcome.State.UNKNOWN ? Severity.WARNING : Severity.ERROR;
            final String targetArtifact = oldOutcome.resolvedClass() != null
                    ? FindingFactory.artifactName(oldOutcome.resolvedClass())
                    : context.targetName();
            findings.add(FindingFactory.reference(ref, newOutcome, severity, false, targetArtifact,
                    hints.hint(ref, newOutcome)));
        });
        return findings;
    }
}
