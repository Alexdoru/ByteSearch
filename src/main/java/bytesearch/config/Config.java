package bytesearch.config;

import bytesearch.core.pattern.MemberPattern;
import bytesearch.report.FindingCode;
import bytesearch.report.Severity;

import java.util.List;
import java.util.Map;

/** The merged contents of one or more config files (SPEC §A4.10). */
public record Config(List<IgnoreRule> ignore, Map<FindingCode, Severity> severity, List<String> ignorePackages,
                     List<ReflectionApi> reflectionApis) {

    public static final Config EMPTY = new Config(List.of(), Map.of(), List.of(), List.of());

    public Config {
        ignore = List.copyOf(ignore);
        severity = Map.copyOf(severity);
        ignorePackages = List.copyOf(ignorePackages);
        reflectionApis = List.copyOf(reflectionApis);
    }

    /**
     * @param code             null matches any code
     * @param consumerArtifact null matches any consumer artifact
     * @param target           null matches any target
     */
    public record IgnoreRule(FindingCode code, String consumerArtifact, MemberPattern target, String reason) {
    }

    /** A reflection helper API for the reflection heuristics (used from M7 on). */
    public record ReflectionApi(String owner, String name, String desc, int classArg, List<Integer> nameArgs) {
    }
}
