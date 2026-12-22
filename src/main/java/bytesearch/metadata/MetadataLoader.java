package bytesearch.metadata;

import bytesearch.core.load.Diagnostics;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.Artifact;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MetadataLoader {

    private MetadataLoader() {
    }

    public static MetadataFile read(Path file) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            final MetadataFile metadata = new Gson().fromJson(reader, MetadataFile.class);
            if (metadata == null) {
                throw new UsageException("Metadata file " + file + " is empty");
            }
            return new MetadataFile(metadata.label(), metadata.version(), metadata.artifacts(), metadata.missing());
        } catch (IOException | JsonParseException e) {
            throw new UsageException("Cannot read metadata file " + file + ": " + e.getMessage());
        }
    }

    /**
     * Gives artifacts the identity of the entry with the same file name, and warns about entries that match no jar.
     *
     * @param artifacts every artifact, nested ones included
     */
    public static void apply(MetadataFile metadata, List<Artifact> artifacts, Diagnostics diagnostics) {
        warnUnmatched(apply(metadata, artifacts), diagnostics);
    }

    /**
     * Gives artifacts the identity of the entry with the same file name.
     *
     * @param artifacts every artifact, nested ones included
     * @return the entries that match no artifact
     */
    public static List<MetadataFile.Entry> apply(MetadataFile metadata, List<Artifact> artifacts) {
        final Map<String, MetadataFile.Entry> byFile = new HashMap<>();
        for (final MetadataFile.Entry entry : metadata.artifacts()) {
            if (entry.file() != null) {
                byFile.put(entry.file(), entry);
            }
        }
        final Set<String> matched = new HashSet<>();
        for (final Artifact artifact : artifacts) {
            final MetadataFile.Entry entry = byFile.get(artifact.getFileName());
            if (entry != null) {
                artifact.applyIdentity(entry.name(), entry.version(), entry.sourceUrlTemplate(), entry.attributes());
                matched.add(entry.file());
            }
        }
        return metadata.artifacts().stream()
                .filter(entry -> entry.file() != null && !matched.contains(entry.file()))
                .toList();
    }

    public static void warnUnmatched(List<MetadataFile.Entry> unmatched, Diagnostics diagnostics) {
        for (final MetadataFile.Entry entry : unmatched) {
            diagnostics.warn("Metadata entry for " + entry.file() + " (" + entry.name() + ") matches no jar");
        }
    }
}
