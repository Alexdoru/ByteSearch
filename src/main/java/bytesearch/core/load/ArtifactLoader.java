package bytesearch.core.load;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.StringPool;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Loads jars (and the jars nested in them) into {@link Artifact}s. */
public final class ArtifactLoader {

    private final Diagnostics diagnostics;
    private final ReflectionApis reflectionApis;

    public ArtifactLoader(Diagnostics diagnostics) {
        this(diagnostics, ReflectionApis.BUILT_IN);
    }

    /** @param reflectionApis the APIs whose calls become reflection facts */
    public ArtifactLoader(Diagnostics diagnostics, ReflectionApis reflectionApis) {
        this.diagnostics = diagnostics;
        this.reflectionApis = reflectionApis;
    }

    /** Loads the given jars in parallel. Returns top-level artifacts in input order; nested ones are their children. */
    public List<Artifact> loadAll(List<Path> jars) {
        return jars.parallelStream().map(this::load).toList();
    }

    public Artifact load(Path jar) {
        final byte[] bytes;
        try {
            bytes = Files.readAllBytes(jar);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + jar + ": " + e.getMessage(), e);
        }
        final String fileName = jar.getFileName().toString();
        return load(bytes, jar, fileName, fileName, null);
    }

    private Artifact load(byte[] bytes, Path path, String fileName, String origin, Artifact parent) {
        final Artifact artifact = new Artifact(path, fileName, origin, parent, sha256(bytes));
        final StringPool pool = new StringPool();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                final String entryName = entry.getName();
                if (entryName.endsWith(".class")) {
                    if (isIndexedClassEntry(entryName)) {
                        parseClass(zip.readAllBytes(), artifact, pool, origin + "!/" + entryName);
                    }
                } else if (RefmapReader.isCandidate(entryName)) {
                    RefmapReader.read(entryName, zip.readAllBytes(), artifact, diagnostics);
                } else if (entryName.endsWith(".jar")) {
                    final String innerName = entryName.substring(entryName.lastIndexOf('/') + 1);
                    load(zip.readAllBytes(), path, innerName, origin + "!/" + entryName, artifact);
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            diagnostics.warn("Cannot read archive " + origin + " completely: " + e.getMessage());
        }
        artifact.setPool(pool.toArray());
        return artifact;
    }

    /** Multi-release variants under META-INF/versions/ and module/package descriptors are not indexed. */
    private static boolean isIndexedClassEntry(String entryName) {
        if (entryName.startsWith("META-INF/versions/")) {
            return false;
        }
        final String simple = entryName.substring(entryName.lastIndexOf('/') + 1);
        return !simple.equals("module-info.class") && !simple.equals("package-info.class");
    }

    private void parseClass(byte[] bytes, Artifact artifact, StringPool pool, String location) {
        final ClassInfo info;
        try {
            info = ClassParser.parse(bytes, artifact, pool, reflectionApis);
        } catch (RuntimeException e) {
            diagnostics.warn("Skipping unparseable class " + location + ": " + e);
            return;
        }
        if (!artifact.addClass(info)) {
            diagnostics.warn("Duplicate class " + info.getName() + " in " + artifact.getOrigin() + ", keeping the first");
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
