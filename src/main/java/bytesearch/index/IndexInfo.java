package bytesearch.index;

import bytesearch.metadata.MetadataFile;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * The info JSON of an index file (SPEC §A6.4), for CI workflows that publish and consume index files.
 *
 * @param artifacts every artifact in the index: classpath and platform, nested jars included
 * @param missing   names from the metadata file's "missing" list
 */
public record IndexInfo(int formatVersion, String toolVersion, String sha256, String label, String version,
                        String created, int artifacts, List<String> missing) {

    public static IndexInfo of(Path file, IndexSummary summary) {
        final IndexHeader header = summary.header();
        return new IndexInfo(header.formatVersion(), header.toolVersion(), sha256(file), header.label(),
                header.version(), header.created(), summary.entries().size(),
                header.missing().stream().map(MetadataFile.Missing::name).toList());
    }

    public String toJson() {
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(this)
                + System.lineSeparator();
    }

    static String sha256(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            final byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) {
                digest.update(buffer, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + file + ": " + e.getMessage(), e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
