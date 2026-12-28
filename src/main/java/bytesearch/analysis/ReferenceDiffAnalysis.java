package bytesearch.analysis;

import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.FieldInfo;
import bytesearch.core.model.Reference;
import bytesearch.core.resolve.Outcome;
import bytesearch.core.world.Trace;
import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

/**
 * SPEC §A4.2: evaluates every reference of every consumer class in the OLD and NEW worlds and reports what the
 * change newly broke, and field references that now resolve to a different field.
 */
public final class ReferenceDiffAnalysis implements Analysis {

    @Override
    public AnalysisResult run(AnalysisContext context) {
        final LongAdder preexisting = new LongAdder();
        final List<Finding> findings = ReferenceUnits.classes(context.consumers(), context).parallelStream()
                .flatMap(consumer -> checkClass(consumer, context, preexisting).stream())
                .toList();
        return new AnalysisResult(findings, preexisting.intValue(), 0);
    }

    private static List<Finding> checkClass(ClassInfo consumer, AnalysisContext context,
                                            LongAdder preexisting) {
        final List<Finding> findings = new ArrayList<>();
        ReferenceUnits.forEach(consumer, (ref, extras) -> {
            final Trace oldTrace = context.oldWorld().newTrace();
            final Outcome oldOutcome = context.oldEvaluator().evaluate(ref, extras, consumer, oldTrace);
            if (!oldOutcome.ok()) {
                preexisting.increment();
                if (context.showPreexisting()) {
                    findings.add(FindingFactory.reference(ref, oldOutcome, Severity.INFO, true,
                            context.targetName()));
                }
                return;
            }
            if (context.skipUntouched() && !oldTrace.touched()) {
                return;
            }
            final Outcome newOutcome = context.newEvaluator().evaluate(ref, extras, consumer,
                    context.newWorld().newTrace());
            if (newOutcome.ok()) {
                final Finding shadowing = fieldShadowing(ref, oldOutcome, newOutcome, context);
                if (shadowing != null) {
                    findings.add(shadowing);
                }
                return;
            }
            final Severity severity = newOutcome.state() == Outcome.State.UNKNOWN ? Severity.WARNING : Severity.ERROR;
            final String targetArtifact = oldOutcome.resolvedClass() != null
                    ? FindingFactory.artifactName(oldOutcome.resolvedClass())
                    : context.targetName();
            findings.add(FindingFactory.reference(ref, newOutcome, severity, false, targetArtifact));
        });
        return findings;
    }

    /** A field reference that still links but now resolves to a different field (a warning, not a crash). */
    private static Finding fieldShadowing(Reference ref, Outcome oldOutcome, Outcome newOutcome,
                                          AnalysisContext context) {
        if (!(oldOutcome.resolvedMember() instanceof FieldInfo oldField)
                || !(newOutcome.resolvedMember() instanceof FieldInfo newField)
                || oldField.owner().equals(newField.owner())) {
            return null;
        }
        final String message = "Field " + ref.targetDisplay() + " now resolves to " + newField.display();
        if (context.newEvaluator().getResolver().isOnFieldLookupPath(ref.owner(), oldField)) {
            return FindingFactory.at(ref)
                    .severity(Severity.WARNING)
                    .code(FindingCode.FIELD_SHADOW_GAINED)
                    .targetArtifact(FindingFactory.artifactName(newOutcome.resolvedClass()))
                    .message(message + ", which hides " + oldField.display())
                    .build();
        }
        if (context.oldEvaluator().getResolver().isOnFieldLookupPath(ref.owner(), newField)) {
            return FindingFactory.at(ref)
                    .severity(Severity.WARNING)
                    .code(FindingCode.FIELD_SHADOW_LOST)
                    .targetArtifact(FindingFactory.artifactName(oldOutcome.resolvedClass()))
                    .message(message + ", which was hidden by " + oldField.display())
                    .build();
        }
        return null;
    }
}
