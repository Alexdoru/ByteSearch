package bytesearch.analysis;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.resolve.Outcome;
import bytesearch.report.Finding;
import bytesearch.report.Severity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

/** SPEC §A4.8: every reference of the classpath resolved against the classpath itself, without a diff. */
public final class WholeClasspathReferenceAnalysis implements Analysis {

    @Override
    public AnalysisResult run(AnalysisContext context) {
        final HintFinder hints = new HintFinder(context.newWorld());
        final LongAdder unknown = new LongAdder();
        final List<Finding> findings = ReferenceUnits.classes(context.consumers(), context).parallelStream()
                .flatMap(info -> checkClass(info, context, hints, unknown).stream())
                .toList();
        return new AnalysisResult(findings, 0, unknown.intValue());
    }

    private static List<Finding> checkClass(ClassInfo info, AnalysisContext context, HintFinder hints,
                                            LongAdder unknown) {
        final List<Finding> findings = new ArrayList<>();
        ReferenceUnits.forEach(info, (ref, extras) -> {
            final Outcome outcome = context.newEvaluator().evaluate(ref, extras, info, context.newWorld().newTrace());
            if (outcome.ok()) {
                return;
            }
            if (outcome.state() == Outcome.State.UNKNOWN) {
                unknown.increment();
                if (context.showUnknown()) {
                    findings.add(FindingFactory.reference(ref, outcome, Severity.INFO, false, null, null));
                }
                return;
            }
            final String targetArtifact = outcome.resolvedClass() != null
                    ? FindingFactory.artifactName(outcome.resolvedClass())
                    : FindingFactory.ownerArtifact(context.newWorld(), ref.owner());
            findings.add(FindingFactory.reference(ref, outcome, Severity.ERROR, false, targetArtifact,
                    hints.hint(ref, outcome)));
        });
        return findings;
    }
}
