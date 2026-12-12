package bytesearch.metadata;

import java.util.List;
import java.util.Map;

/** The metadata file of SPEC §A3.2. */
public record MetadataFile(String label, String version, List<Entry> artifacts, List<Missing> missing) {

    public static final MetadataFile EMPTY = new MetadataFile(null, null, List.of(), List.of());

    public MetadataFile {
        artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
        missing = missing == null ? List.of() : List.copyOf(missing);
    }

    public record Entry(String file, String name, String version, String sourceUrlTemplate,
                        Map<String, String> attributes) {
    }

    public record Missing(String name, String version, String reason) {
    }
}
