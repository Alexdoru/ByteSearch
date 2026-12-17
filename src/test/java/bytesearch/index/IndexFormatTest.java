package bytesearch.index;

import bytesearch.core.load.ArtifactLoader;
import bytesearch.core.load.Diagnostics;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.AnnotationInfo;
import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;
import bytesearch.core.model.Reference;
import bytesearch.core.model.ReferenceKind;
import bytesearch.metadata.MetadataFile;
import bytesearch.support.Fixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexFormatTest {

    private static final String ANNOTATION = """
            package p;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface All {
                int i(); long j(); float f(); double d(); char c(); byte b(); short s(); boolean z();
                String str(); Class<?> type(); RetentionPolicy e(); Retention nested(); int[] ints(); String[] strs();
                ElementType[] targets() default {ElementType.FIELD, ElementType.METHOD};
            }
            """;

    private static final String USES = """
            package p;
            import java.lang.annotation.*;
            @All(i = -5, j = 1L << 40, f = 1.5f, d = -2.25, c = 'x', b = (byte) -1, s = (short) 300, z = true,
                 str = "s", type = String[].class, e = RetentionPolicy.RUNTIME,
                 nested = @Retention(RetentionPolicy.SOURCE), ints = {1, -2}, strs = {})
            public class Uses implements Runnable {
                public static final String WEIRD = "\\uD800 lone surrogate";
                @Deprecated private int x;
                private class Inner { int get() { return x; } }
                public void accept(int first, @Deprecated String second) { }
                public void run() {
                    final Runnable r = () -> System.out.println(WEIRD + x);
                    r.run();
                    final java.util.function.Supplier<Object> s = Inner::new;
                }
            }
            """;

    @TempDir
    Path dir;

    private Artifact loadFixture() {
        final Map<String, byte[]> inner = Fixture.compile(17, List.of(), List.of("package q; public class InNested { }"));
        final Map<String, byte[]> entries = new LinkedHashMap<>(Fixture.compile(17, List.of(), List.of(ANNOTATION, USES)));
        entries.put("libs/inner.jar", Fixture.readAll(Fixture.writeJar(dir.resolve("inner.jar"), inner)));
        entries.put("mixins.test.json", """
                { "package": "p.mixin", "mixins": ["A"], "client": ["B"] }
                """.getBytes(StandardCharsets.UTF_8));
        final Artifact artifact = new ArtifactLoader(new Diagnostics())
                .load(Fixture.writeJar(dir.resolve("outer.jar"), entries));
        artifact.applyIdentity("Outer", "1.2", "https://example.com/{path}#L{line}", Map.of("side", "BOTH"));
        return artifact;
    }

    private static IndexHeader header(int formatVersion, String toolVersion) {
        return new IndexHeader(formatVersion, toolVersion, "2026-12-13T10:00:00Z", "label", "v1",
                List.of(new MetadataFile.Missing("Private", null, "private repository")), "[]");
    }

    @Test
    void roundTripKeepsEverythingAnalysesUse() {
        final Artifact outer = loadFixture();
        final Artifact platform = new ArtifactLoader(new Diagnostics()).load(Fixture.writeJar(dir.resolve("p.jar"),
                Fixture.compile(17, List.of(), List.of("package plat; public abstract class Base { }"))));
        final Path file = dir.resolve("out/test.bsindex");
        final IndexHeader header = header(BinaryIndexFormat.FORMAT_VERSION, "1.0");
        IndexFormat.current().write(new IndexData(header, List.of(outer), List.of(platform)), file);

        final IndexData read = IndexFormat.current().read(file, entry -> true);
        assertEquals(header, read.header());
        IndexAssertions.assertSameArtifacts(List.of(outer), read.classpath());
        IndexAssertions.assertSameArtifacts(List.of(platform), read.platform());

        final ClassInfo uses = read.classpath().get(0).find("p/Uses");
        final Map<String, Object> values = uses.getAnnotations().get(0).values();
        assertEquals(-5, values.get("i"));
        assertEquals(1L << 40, values.get("j"));
        assertEquals('x', values.get("c"));
        assertEquals((short) 300, values.get("s"));
        assertEquals(new AnnotationInfo.TypeValue("[Ljava/lang/String;"), values.get("type"));
        assertEquals(List.of(1, -2), values.get("ints"));
        final List<List<AnnotationInfo>> parameters = uses.findMethod("accept", "(ILjava/lang/String;)V")
                .parameterAnnotations();
        assertEquals(List.of(), parameters.get(0));
        assertEquals("Ljava/lang/Deprecated;", parameters.get(1).get(0).desc());
        assertEquals(List.of(new AnnotationInfo.EnumValue("Ljava/lang/annotation/ElementType;", "FIELD"),
                        new AnnotationInfo.EnumValue("Ljava/lang/annotation/ElementType;", "METHOD")),
                read.classpath().get(0).find("p/All").findMethod("targets", "()[Ljava/lang/annotation/ElementType;")
                        .annotationDefault());
        final List<String> strings = uses.references().stream()
                .filter(r -> r.kind() == ReferenceKind.STRING_CONSTANT).map(Reference::owner).toList();
        assertTrue(strings.stream().anyMatch(s -> s.contains("\uD800 lone surrogate")), strings.toString());
        assertEquals("outer.jar!/libs/inner.jar", read.classpath().get(0).getChildren().get(0).getOrigin());
    }

    @Test
    void stringsAreInternedAcrossArtifacts() {
        final Path file = dir.resolve("a.bsindex");
        IndexFormat.current().write(new IndexData(header(BinaryIndexFormat.FORMAT_VERSION, "1.0"),
                List.of(loadFixture()), List.of()), file);
        final Artifact first = IndexFormat.current().read(file, entry -> true).classpath().get(0);
        final Artifact second = IndexFormat.current().read(file, entry -> true).classpath().get(0);
        assertTrue(first.find("p/Uses").getSuperName() == second.find("p/Uses").getSuperName());
    }

    @Test
    void skippedArtifactsAndTheirNestedJarsAreNotLoaded() throws Exception {
        final Artifact other = new ArtifactLoader(new Diagnostics()).load(Fixture.writeJar(dir.resolve("other.jar"),
                Fixture.compile(17, List.of(), List.of("package o; public class Other { }"))));
        final Path file = dir.resolve("a.bsindex");
        IndexFormat.current().write(new IndexData(header(BinaryIndexFormat.FORMAT_VERSION, "1.0"),
                List.of(loadFixture(), other), List.of()), file);

        final IndexSummary summary = IndexFormat.current().summary(file);
        assertEquals(List.of("Outer", "inner", "other"), summary.entries().stream().map(IndexEntry::name).toList());
        assertEquals(List.of(-1, 0, -1), summary.entries().stream().map(IndexEntry::parent).toList());
        assertEquals(Files.size(file), summary.fileSize());

        final IndexData read = IndexFormat.current().read(file, entry -> !entry.name().equals("Outer"));
        assertEquals(1, read.classpath().size());
        assertNotNull(read.classpath().get(0).find("o/Other"));
    }

    @Test
    void otherFormatVersionIsRejectedNamingTheToolVersionItNeeds() {
        final Path file = dir.resolve("future.bsindex");
        IndexFormat.current().write(new IndexData(header(2, "9.9.9"), List.of(loadFixture()), List.of()), file);
        final IndexFormatException e = assertThrows(IndexFormatException.class,
                () -> IndexFormat.current().read(file, entry -> true));
        assertTrue(e.getMessage().contains("format version 2") && e.getMessage().contains("bytesearch 9.9.9"),
                e.getMessage());
        assertThrows(IndexFormatException.class, () -> IndexFormat.current().summary(file));
    }

    @Test
    void foreignAndDamagedFilesAreUsageErrors() throws Exception {
        final Path foreign = dir.resolve("foreign.bsindex");
        Files.writeString(foreign, "not an index");
        assertTrue(assertThrows(UsageException.class, () -> IndexFormat.current().summary(foreign)).getMessage()
                .contains("not a ByteSearch index file"));

        final Path file = dir.resolve("a.bsindex");
        IndexFormat.current().write(new IndexData(header(BinaryIndexFormat.FORMAT_VERSION, "1.0"),
                List.of(loadFixture()), List.of()), file);
        final byte[] bytes = Files.readAllBytes(file);
        final Path truncated = dir.resolve("truncated.bsindex");
        Files.write(truncated, Arrays.copyOf(bytes, bytes.length - 20));
        assertThrows(UsageException.class, () -> IndexFormat.current().read(truncated, entry -> true));

        final Path flipped = dir.resolve("flipped.bsindex");
        final byte[] damaged = bytes.clone();
        damaged[damaged.length - 30] ^= 0x55;
        Files.write(flipped, damaged);
        assertThrows(UsageException.class, () -> IndexFormat.current().read(flipped, entry -> true));
    }
}
