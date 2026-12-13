package bytesearch.index;

import bytesearch.ToolInfo;
import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.model.Artifact;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The previous index file of an incremental build (SPEC §A6.3): artifacts whose jar has the same sha256 are taken
 * from it instead of being parsed again. Only an index written by the same tool version with the same extraction
 * settings is used, since a newer tool may extract more or differently.
 */
final class PreviousIndex implements ArtifactLoader.Reuse {

    private final IndexFormat format;
    private final Path file;
    private final Map<String, IndexEntry> topLevelBySha = new HashMap<>();
    private final AtomicInteger reused = new AtomicInteger();

    private PreviousIndex(IndexFormat format, Path file, IndexSummary summary) {
        this.format = format;
        this.file = file;
        for (final IndexEntry entry : summary.entries()) {
            if (entry.topLevel() && entry.sha256() != null) {
                topLevelBySha.putIfAbsent(entry.sha256(), entry);
            }
        }
    }

    /** @return null, with a warning, if the previous index can't be reused */
    static PreviousIndex open(IndexFormat format, Path file, String reflectionApis, Diagnostics diagnostics) {
        final IndexSummary summary;
        try {
            summary = format.summary(file);
        } catch (IndexFormatException e) {
            diagnostics.warn("Not reusing the previous index: " + e.getMessage());
            return null;
        }
        if (!summary.header().toolVersion().equals(ToolInfo.version())) {
            diagnostics.warn("Not reusing the previous index " + file + ": it was written by bytesearch "
                    + summary.header().toolVersion() + ", this is " + ToolInfo.version());
            return null;
        }
        if (!Objects.equals(summary.header().reflectionApis(), reflectionApis)) {
            diagnostics.warn("Not reusing the previous index " + file + ": it was built with other reflectionApis");
            return null;
        }
        return new PreviousIndex(format, file, summary);
    }

    @Override
    public Artifact find(Path jar, String sha256) {
        final IndexEntry entry = topLevelBySha.get(sha256);
        if (entry == null) {
            return null;
        }
        final IndexData data = format.read(file, entry::equals);
        final List<Artifact> tops = entry.role() == IndexEntry.Role.PLATFORM ? data.platform() : data.classpath();
        final String fileName = jar.getFileName().toString();
        reused.incrementAndGet();
        return ArtifactCopies.rebind(tops.get(0), jar, fileName, fileName, null);
    }

    int reusedCount() {
        return reused.get();
    }
}
