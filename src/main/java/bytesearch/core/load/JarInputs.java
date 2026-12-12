package bytesearch.core.load;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Expands jar-set arguments (SPEC §A3.1): a file is taken as is, a directory is scanned non-recursively for
 * {@code *.jar}/{@code *.zip}, and a path ending in {@code /**} is scanned recursively. Results are sorted so the
 * order is deterministic.
 */
public final class JarInputs {

    private JarInputs() {
    }

    public static List<Path> expand(List<String> args) {
        final List<Path> result = new ArrayList<>();
        for (final String arg : args) {
            final boolean recursive = arg.endsWith("/**") || arg.endsWith("\\**");
            final Path path = Path.of(recursive ? arg.substring(0, arg.length() - 3) : arg);
            if (Files.isDirectory(path)) {
                result.addAll(scan(path, recursive));
            } else if (recursive) {
                throw new UsageException("Not a directory: " + path);
            } else if (Files.isRegularFile(path)) {
                result.add(path);
            } else {
                throw new UsageException("No such file or directory: " + path);
            }
        }
        return result;
    }

    private static List<Path> scan(Path dir, boolean recursive) {
        try (Stream<Path> stream = recursive ? Files.walk(dir) : Files.list(dir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(JarInputs::isArchive)
                    .sorted((a, b) -> dir.relativize(a).toString().replace('\\', '/')
                            .compareTo(dir.relativize(b).toString().replace('\\', '/')))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot scan " + dir + ": " + e.getMessage(), e);
        }
    }

    private static boolean isArchive(Path path) {
        final String name = path.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        return name.endsWith(".jar") || name.endsWith(".zip");
    }
}
