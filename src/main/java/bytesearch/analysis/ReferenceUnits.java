package bytesearch.analysis;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.RefRole;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Walks the references of a class that are evaluated: string constants and reflection facts are skipped, and a
 * lambda's marker and bridge references are passed along with its LAMBDA_SAM reference instead of on their own.
 */
final class ReferenceUnits {

    private ReferenceUnits() {
    }

    static void forEach(ClassInfo info, BiConsumer<Reference, List<Reference>> action) {
        final List<Reference> refs = info.references();
        for (int i = 0; i < refs.size(); i++) {
            final Reference ref = refs.get(i);
            if (ref.kind() == ReferenceKind.STRING_CONSTANT || ref.kind() == ReferenceKind.REFLECTION
                    || ref.role() == RefRole.LAMBDA_BRIDGE || ref.role() == RefRole.LAMBDA_MARKER) {
                continue;
            }
            action.accept(ref, ref.role() == RefRole.LAMBDA_SAM ? lambdaExtras(refs, i) : List.of());
        }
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

    /** Identifies "the same reference" across OLD and NEW target classes (SPEC §A4.4). */
    static String key(Reference ref) {
        return ref.kind() + "|" + ref.owner() + "|" + ref.name() + "|" + ref.desc();
    }

    /** Classes of the given artifacts that are checked (not in an ignored package). */
    static List<ClassInfo> classes(List<Artifact> artifacts, AnalysisContext context) {
        final List<ClassInfo> result = new ArrayList<>();
        for (final Artifact artifact : artifacts) {
            for (final ClassInfo info : artifact.classes()) {
                if (!context.isIgnored(info.getName())) {
                    result.add(info);
                }
            }
        }
        return result;
    }
}
