package bytesearch.core.load;

import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JDK classes of the running JVM, read lazily from {@code jrt:/}, plus an optional Java 8 {@code rt.jar} consulted
 * after it (for classes removed from newer JDKs). JDK classes are parsed without method bodies.
 */
public final class JdkClassSource {

    private final Artifact artifact = Artifact.synthetic("jdk");
    private final FileSystem jrt;
    private final Map<String, List<String>> modulesByPackage;
    private final Artifact rtJar;
    private final ConcurrentHashMap<String, Optional<ClassInfo>> cache = new ConcurrentHashMap<>();

    public JdkClassSource(Artifact rtJar) {
        this.rtJar = rtJar;
        this.jrt = FileSystems.getFileSystem(URI.create("jrt:/"));
        this.modulesByPackage = readPackages(jrt);
    }

    /**
     * jrt:/packages can list several modules for one package, including modules that only hold one of its
     * subpackages (java.awt lists java.datatransfer for java.awt.datatransfer), so every listed module is kept.
     */
    private static Map<String, List<String>> readPackages(FileSystem jrt) {
        final Map<String, List<String>> result = new HashMap<>();
        try (DirectoryStream<Path> packages = Files.newDirectoryStream(jrt.getPath("/packages"))) {
            for (final Path pkg : packages) {
                final String pkgName = pkg.getFileName().toString().replace('.', '/');
                try (DirectoryStream<Path> modules = Files.newDirectoryStream(pkg)) {
                    for (final Path module : modules) {
                        result.computeIfAbsent(pkgName, k -> new ArrayList<>()).add(module.getFileName().toString());
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the JDK class list from jrt:/", e);
        }
        return result;
    }

    public ClassInfo find(String name) {
        final int slash = name.lastIndexOf('/');
        final List<String> modules = modulesByPackage.get(slash < 0 ? "" : name.substring(0, slash));
        if (modules != null) {
            final ClassInfo info = cache.computeIfAbsent(name, n -> Optional.ofNullable(read(modules, n))).orElse(null);
            if (info != null) {
                return info;
            }
        }
        return rtJar == null ? null : rtJar.find(name);
    }

    private ClassInfo read(List<String> modules, String name) {
        for (final String module : modules) {
            final Path path = jrt.getPath("/modules", module, name + ".class");
            if (Files.isRegularFile(path)) {
                try {
                    return ClassParser.parse(Files.readAllBytes(path), artifact, null, ReflectionApis.BUILT_IN);
                } catch (IOException e) {
                    throw new UncheckedIOException("Cannot read JDK class " + name, e);
                }
            }
        }
        return null;
    }

    public Artifact getArtifact() {
        return artifact;
    }
}
