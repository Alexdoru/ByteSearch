package bytesearch.index;

import java.nio.file.Path;
import java.util.function.Predicate;

/**
 * Reads and writes index files. Analyses only see the model objects of {@link IndexData}, so the format can change
 * (or another one be added) without touching them (SPEC §A6.3).
 */
public interface IndexFormat {

    static IndexFormat current() {
        return BinaryIndexFormat.INSTANCE;
    }

    /** The format version this implementation reads and writes. */
    int formatVersion();

    /** Writes the file atomically: the target is only replaced once it's complete. */
    void write(IndexData data, Path file);

    /** @throws IndexFormatException if the file has another format version */
    IndexSummary summary(Path file);

    /**
     * @param include which top-level artifacts to load; the jars nested in a skipped one are skipped too
     * @throws IndexFormatException if the file has another format version
     */
    IndexData read(Path file, Predicate<IndexEntry> include);
}
