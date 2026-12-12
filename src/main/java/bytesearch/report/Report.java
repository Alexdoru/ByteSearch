package bytesearch.report;

import java.util.List;
import java.util.Map;

/** Everything a renderer needs: findings plus run metadata (SPEC §A4.9). */
public record Report(String tool, String toolVersion, String command, String label, String classpathVersion,
                     boolean platformProvided, List<Input> inputs, List<MissingArtifact> missing,
                     Map<String, Long> timingsMs, Counts counts, List<Finding> findings, List<String> diagnostics) {

    public record Input(String role, String name, String version, String file, String origin, String sha256,
                        String sourceUrlTemplate, Map<String, String> attributes) {
    }

    public record MissingArtifact(String name, String version, String reason) {
    }

    /** @param preexisting problems that already existed before the change, whether listed or not */
    public record Counts(int errors, int warnings, int infos, int preexisting) {
    }
}
