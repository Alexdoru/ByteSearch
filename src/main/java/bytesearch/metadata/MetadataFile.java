package bytesearch.metadata;

import java.util.List;
import java.util.Map;

/**
 * The metadata file of SPEC §A3.2.
 *
 * @param missing null when the file has no "missing" list, so update-index can tell it from an empty one
 */
public record MetadataFile(String label, String version, List<Entry> artifacts, List<Missing> missing) {

    public static final MetadataFile EMPTY = new MetadataFile(null, null, List.of(), null);

    public MetadataFile {
        artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
        missing = missing == null ? null : List.copyOf(missing);
    }

    public List<Missing> missingOrEmpty() {
        return missing == null ? List.of() : missing;
    }

    public record Entry(String file, String name, String version, String sourceUrlTemplate,
                        Map<String, String> attributes) {
    }

    public record Missing(String name, String version, String reason) {
    }
}
