package bytesearch.report;

import java.util.List;
import java.util.Map;

/**
 * Everything a renderer needs: findings plus run metadata (SPEC §A4.9).
 *
 * @param mode  "diff" (a change to one artifact) or "all" (the whole classpath)
 * @param index the index file the classpath came from, or null
 */
public record Report(String tool, String toolVersion, String command, String mode, String label,
                     String classpathVersion, boolean platformProvided, IndexFile index, List<Input> inputs,
                     List<MissingArtifact> missing, Map<String, Long> timingsMs, Counts counts,
                     List<Finding> findings, List<String> diagnostics) {

    public record Input(String role, String name, String version, String file, String origin, String sha256,
                        String sourceUrlTemplate, Map<String, String> attributes) {
    }

    public record MissingArtifact(String name, String version, String reason) {
    }

    /** @param file the index file's name */
    public record IndexFile(String file, int formatVersion, String toolVersion, String created) {
    }

    /**
     * @param errors      counted errors (not pre-existing, not ignored), as problems: findings with the same severity,
     *                    code, target and message in one consumer artifact count once; likewise warnings and infos
     * @param preexisting problems that already existed before the change, whether listed or not
     * @param unknown     references that couldn't be decided (--all mode), whether listed or not
     * @param ignored     problems matched by an "ignore" entry of the config file, counted like errors
     */
    public record Counts(int errors, int warnings, int infos, int preexisting, int unknown, int ignored) {
    }
}
