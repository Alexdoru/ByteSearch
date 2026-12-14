package bytesearch.report;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Groups the findings of one problem (SPEC §A4.9): within a consumer artifact, the same severity, code, target member
 * and message reached from several consumer methods is one problem, shown once with every location under it.
 */
public final class FindingGroups {

    private FindingGroups() {
    }

    /** @return groups in order of their first finding */
    public static List<Group> group(List<Finding> findings) {
        final Map<Key, List<Finding>> groups = new LinkedHashMap<>();
        for (final Finding finding : findings) {
            groups.computeIfAbsent(Key.of(finding), k -> new ArrayList<>()).add(finding);
        }
        return groups.values().stream().map(Group::new).toList();
    }

    /** The number of groups whose findings match. */
    public static int count(List<Finding> findings, Predicate<Finding> filter) {
        return group(findings.stream().filter(filter).toList()).size();
    }

    /** @param findings at least one; they differ only in where the problem occurs */
    public record Group(List<Finding> findings) {

        public Group {
            findings = List.copyOf(findings);
        }

        /** The finding whose severity, code, target and message the whole group shares. */
        public Finding first() {
            return findings.get(0);
        }

        public int size() {
            return findings.size();
        }
    }

    private record Key(String consumerArtifact, String consumerVersion, Severity severity, FindingCode code,
                       boolean preexisting, boolean ignored, String ignoreReason, String targetArtifact,
                       String targetMember, String message) {

        static Key of(Finding f) {
            return new Key(f.consumerArtifact(), f.consumerVersion(), f.severity(), f.code(), f.preexisting(),
                    f.ignored(), f.ignoreReason(), f.targetArtifact(), f.targetMember(), f.message());
        }
    }
}
