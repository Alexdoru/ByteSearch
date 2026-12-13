package bytesearch.config;

import bytesearch.report.Finding;
import bytesearch.report.Severity;

import java.util.List;

/** Applies a config's severity overrides and ignore rules to findings. */
public final class FindingPolicy {

    private final Config config;

    public FindingPolicy(Config config) {
        this.config = config;
    }

    public List<Finding> apply(List<Finding> findings) {
        return findings.stream().map(this::apply).toList();
    }

    private Finding apply(Finding finding) {
        Finding result = finding;
        final Severity override = config.severity().get(finding.code());
        if (override != null && !finding.preexisting()) {
            result = result.toBuilder().severity(override).build();
        }
        for (final Config.IgnoreRule rule : config.ignore()) {
            if (matches(rule, result)) {
                return result.toBuilder().ignored(true, rule.reason()).build();
            }
        }
        return result;
    }

    private static boolean matches(Config.IgnoreRule rule, Finding finding) {
        return (rule.code() == null || rule.code() == finding.code())
                && (rule.consumerArtifact() == null || rule.consumerArtifact().equals(finding.consumerArtifact()))
                && (rule.target() == null || rule.target().matchesDisplay(finding.targetMember()));
    }
}
