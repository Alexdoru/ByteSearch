package bytesearch.support;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Compiles Java sources in memory into jars for fixture-based tests. */
public final class Fixture {

    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);
    private static final Pattern TYPE = Pattern.compile(
            "(?:public\\s+|abstract\\s+|final\\s+|sealed\\s+|strictfp\\s+)*(?:class|interface|enum|record|@interface)\\s+(\\w+)");

    private Fixture() {
    }

    /**
     * Compiles the sources and returns class file bytes by entry name ({@code p/Foo.class}). The compiler output is
     * left in a new subdirectory of {@code dir}, which should be inside the test's {@code @TempDir}.
     */
    public static Map<String, byte[]> compile(Path dir, int release, List<Path> classpath, List<String> sources) {
        if (sources.isEmpty()) {
            return Map.of();
        }
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        final Path out;
        try {
            Files.createDirectories(dir);
            out = Files.createTempDirectory(dir, "compiled");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        final DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            final List<JavaFileObject> units = sources.stream().map(Fixture::source).collect(Collectors.toList());
            final List<String> options = new ArrayList<>(List.of("--release", String.valueOf(release), "-g",
                    "-proc:none", "-nowarn", "-Xlint:-options", "-d", out.toString()));
            if (!classpath.isEmpty()) {
                options.add("-classpath");
                options.add(classpath.stream().map(Path::toString)
                        .collect(Collectors.joining(java.io.File.pathSeparator)));
            }
            final boolean ok = compiler.getTask(null, files, diagnostics, options, null, units).call();
            if (!ok) {
                throw new IllegalStateException("Fixture compilation failed:\n" + diagnostics.getDiagnostics().stream()
                        .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                        .map(Object::toString)
                        .collect(Collectors.joining("\n")));
            }
            final Map<String, byte[]> classes = new java.util.TreeMap<>();
            try (Stream<Path> walk = Files.walk(out)) {
                for (final Path file : walk.filter(Files::isRegularFile).toList()) {
                    classes.put(out.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
                }
            }
            return classes;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Path writeJar(Path jar, Map<String, byte[]> entries) {
        try {
            Files.createDirectories(jar.toAbsolutePath().getParent());
            try (OutputStream file = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(file)) {
                for (final Map.Entry<String, byte[]> entry : entries.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            return jar;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] readAll(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JavaFileObject source(String code) {
        final Matcher pkg = PACKAGE.matcher(code);
        final Matcher type = TYPE.matcher(code);
        if (!type.find()) {
            throw new IllegalArgumentException("No type declaration in fixture source:\n" + code);
        }
        final String name = (pkg.find() ? pkg.group(1).replace('.', '/') + "/" : "") + type.group(1);
        return new SimpleJavaFileObject(URI.create("string:///" + name + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
    }
}
