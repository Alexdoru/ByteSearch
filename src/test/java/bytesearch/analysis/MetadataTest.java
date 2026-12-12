package bytesearch.analysis;

import bytesearch.report.Finding;
import bytesearch.report.FindingCode;
import bytesearch.report.Report;
import bytesearch.support.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static bytesearch.support.Findings.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetadataTest {

    @TempDir
    Path dir;

    @Test
    void metadataIdentityLinksAndMissingArtifactsReachTheReport() throws Exception {
        final Path metadata = dir.resolve("metadata.json");
        Files.writeString(metadata, """
                {
                  "label": "Example classpath",
                  "version": "2026.12",
                  "artifacts": [
                    { "file": "consumer.jar", "name": "Consumer", "version": "1.2.3",
                      "sourceUrlTemplate": "https://example.com/src/{path}#L{line}",
                      "attributes": { "side": "BOTH" } },
                    { "file": "target.jar", "name": "Target", "version": "4.0" },
                    { "file": "absent.jar", "name": "Absent", "version": "0.1" }
                  ],
                  "missing": [ { "name": "Private", "version": "9", "reason": "private repository" } ]
                }
                """);
        final Scenario scenario = new Scenario(dir)
                .old("package t; public class Api { public static void gone() { } }")
                .newer("package t; public class Api { }")
                .consumer("package c;\npublic class User {\n    void use() {\n        t.Api.gone();\n    }\n}\n")
                .options(b -> b.metadata(metadata));
        final Report report = scenario.run();
        final Finding finding = single(report.findings(), FindingCode.MISSING_METHOD);
        assertEquals("Consumer", finding.consumerArtifact());
        assertEquals("1.2.3", finding.consumerVersion());
        assertEquals("Target", finding.targetArtifact());
        assertEquals("https://example.com/src/c/User.java#L4", finding.sourceUrl());
        assertEquals("Example classpath", report.label());
        assertEquals("2026.12", report.classpathVersion());
        assertEquals(1, report.missing().size());
        assertEquals("Private", report.missing().get(0).name());
        assertTrue(report.diagnostics().stream().anyMatch(d -> d.contains("absent.jar")), report.diagnostics().toString());
        final Report.Input consumerInput = report.inputs().stream()
                .filter(i -> i.name().equals("Consumer")).findFirst().orElseThrow();
        assertEquals(Map.of("side", "BOTH"), consumerInput.attributes());
        assertEquals("CLASSPATH", consumerInput.role());
    }

    @Test
    void noLinkForNonJavaSourcesWhenTheTemplateUsesPath() throws Exception {
        final Path metadata = dir.resolve("metadata.json");
        Files.writeString(metadata, """
                { "artifacts": [ { "file": "consumer.jar", "name": "Consumer",
                    "sourceUrlTemplate": "https://example.com/{path}#L{line}" } ] }
                """);
        final Finding finding = single(new Scenario(dir)
                .old("package t; public class Api { public static void gone() { } }")
                .newer("package t; public class Api { }")
                .consumerClass("c/Dyn", bytesearch.support.Asm.classWithRun("c/Dyn", org.objectweb.asm.Opcodes.V1_8,
                        mv -> mv.visitMethodInsn(org.objectweb.asm.Opcodes.INVOKESTATIC, "t/Api", "gone", "()V", false)))
                .options(b -> b.metadata(metadata))
                .findings(), FindingCode.MISSING_METHOD);
        assertEquals("https://example.com/c/Dyn.java#L10", finding.sourceUrl());

        final Path kotlinMetadata = dir.resolve("kotlin.json");
        Files.writeString(kotlinMetadata, Files.readString(metadata));
        final byte[] kotlinClass = bytesearch.support.Asm.classWithRun("c/Kt", org.objectweb.asm.Opcodes.V1_8,
                mv -> mv.visitMethodInsn(org.objectweb.asm.Opcodes.INVOKESTATIC, "t/Api", "gone", "()V", false));
        final Finding kotlin = single(new Scenario(dir.resolve("kt"))
                .old("package t; public class Api { public static void gone() { } }")
                .newer("package t; public class Api { }")
                .consumerClass("c/Kt", renameSource(kotlinClass))
                .options(b -> b.metadata(kotlinMetadata))
                .findings(), FindingCode.MISSING_METHOD);
        assertNull(kotlin.sourceUrl());
    }

    private static byte[] renameSource(byte[] bytes) {
        final org.objectweb.asm.ClassReader reader = new org.objectweb.asm.ClassReader(bytes);
        final org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        reader.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9, writer) {
            @Override
            public void visitSource(String source, String debug) {
                super.visitSource("Kt.kt", debug);
            }
        }, 0);
        return writer.toByteArray();
    }
}
