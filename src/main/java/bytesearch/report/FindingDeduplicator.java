package bytesearch.report;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Collapses findings with the same (code, consumer artifact, consumer class, consumer method, target member) into
 * one listing all line numbers, and sorts the result: most severe first, then by consumer and target.
 */
public final class FindingDeduplicator {

    /** Artifact names regardless of case, as file managers sort them; the case only breaks ties. */
    public static final Comparator<String> NAME_ORDER = String.CASE_INSENSITIVE_ORDER
            .thenComparing(Comparator.naturalOrder());

    public static final Comparator<Finding> ORDER = Comparator
            .comparing(Finding::severity)
            .thenComparing(Finding::preexisting)
            .thenComparing(Finding::ignored)
            .thenComparing(Finding::consumerArtifact, Comparator.nullsFirst(NAME_ORDER))
            .thenComparing(Finding::consumerClass, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(Finding::consumerMethod, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(Finding::code)
            .thenComparing(Finding::targetMember, Comparator.nullsFirst(Comparator.naturalOrder()));

    private FindingDeduplicator() {
    }

    public static List<Finding> deduplicate(List<Finding> findings) {
        final Map<Key, Finding> first = new LinkedHashMap<>();
        final Map<Key, TreeSet<Integer>> lines = new LinkedHashMap<>();
        for (final Finding finding : findings) {
            final Key key = new Key(finding.code(), finding.preexisting(), finding.consumerArtifact(),
                    finding.consumerClass(), finding.consumerMethod(), finding.targetMember());
            first.putIfAbsent(key, finding);
            final TreeSet<Integer> merged = lines.computeIfAbsent(key, k -> new TreeSet<>());
            for (final Integer line : finding.lines()) {
                if (line != null && line > 0) {
                    merged.add(line);
                }
            }
        }
        final List<Finding> result = new ArrayList<>();
        first.forEach((key, finding) -> result.add(finding.toBuilder().lines(List.copyOf(lines.get(key))).build()));
        result.sort(ORDER);
        return result;
    }

    private record Key(FindingCode code, boolean preexisting, String consumerArtifact, String consumerClass,
                       String consumerMethod, String targetMember) {
    }
}
