package bytesearch.report;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Groups a report's findings the way renderers show them. */
final class ReportSections {

    private ReportSections() {
    }

    /** Counted findings by consumer artifact; artifacts with the most severe findings first. */
    static Map<String, List<Finding>> byArtifact(List<Finding> findings) {
        final Map<String, List<Finding>> groups = new LinkedHashMap<>();
        for (final Finding finding : findings) {
            if (finding.counts()) {
                groups.computeIfAbsent(heading(finding), k -> new ArrayList<>()).add(finding);
            }
        }
        final List<Map.Entry<String, List<Finding>>> entries = new ArrayList<>(groups.entrySet());
        entries.sort(Comparator.comparing((Map.Entry<String, List<Finding>> e) -> e.getValue().get(0).severity())
                .thenComparing(Map.Entry::getKey, FindingDeduplicator.NAME_ORDER));
        final Map<String, List<Finding>> sorted = new LinkedHashMap<>();
        entries.forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    static List<Finding> preexisting(List<Finding> findings) {
        return findings.stream().filter(f -> f.preexisting() && !f.ignored()).toList();
    }

    static List<Finding> ignored(List<Finding> findings) {
        return findings.stream().filter(Finding::ignored).toList();
    }

    static String heading(Finding f) {
        final String name = f.consumerArtifact() == null ? "(unknown artifact)" : f.consumerArtifact();
        return f.consumerVersion() == null ? name : name + " " + f.consumerVersion();
    }

    static String location(Finding f) {
        final StringBuilder out = new StringBuilder(f.consumerClass());
        if (f.consumerMethod() != null) {
            out.append('.').append(f.consumerMethod());
        }
        return out.toString();
    }

    static String lines(Finding f) {
        if (f.lines().isEmpty()) {
            return "";
        }
        final StringBuilder out = new StringBuilder(f.lines().size() == 1 ? "line " : "lines ");
        for (int i = 0; i < f.lines().size(); i++) {
            out.append(i == 0 ? "" : ", ").append(f.lines().get(i));
        }
        return out.toString();
    }

    /**
     * Counted problems (see {@link FindingGroups}) per code, most frequent first, then in declaration order; codes
     * without problems are left out.
     */
    static Map<FindingCode, Integer> countsByCode(List<Finding> findings) {
        final Map<FindingCode, Integer> counts = new EnumMap<>(FindingCode.class);
        for (final FindingGroups.Group group : FindingGroups.group(findings.stream().filter(Finding::counts).toList())) {
            counts.merge(group.first().code(), 1, Integer::sum);
        }
        final Map<FindingCode, Integer> sorted = new LinkedHashMap<>();
        counts.entrySet().stream()
                .sorted(Map.Entry.<FindingCode, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    static String plural(int count, String word) {
        return count + " " + word + (count == 1 ? "" : "s");
    }

    static String summary(Report.Counts counts) {
        return plural(counts.errors(), "error") + ", " + plural(counts.warnings(), "warning");
    }
}
