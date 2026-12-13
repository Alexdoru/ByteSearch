package bytesearch.analysis;

import bytesearch.core.model.Artifact;
import bytesearch.report.Finding;

import java.util.List;

/** Builds source links from an artifact's sourceUrlTemplate (SPEC §A3.2, §A4.9). */
final class SourceLinks {

    private SourceLinks() {
    }

    static String link(Finding finding, List<Artifact> consumers) {
        final String template = templateOf(finding, consumers);
        if (template == null) {
            return null;
        }
        final boolean usesPath = template.contains("{path}");
        final String sourceFile = finding.sourceFile();
        if (usesPath && (sourceFile == null || !sourceFile.endsWith(".java"))) {
            return null;
        }
        final String className = finding.consumerClass();
        final int slash = className.lastIndexOf('/');
        final String path = (slash < 0 ? "" : className.substring(0, slash + 1)) + (sourceFile == null ? "" : sourceFile);
        String url = template;
        if (finding.lines().isEmpty()) {
            final int hash = url.lastIndexOf('#', url.indexOf("{line}"));
            url = hash >= 0 && url.contains("{line}") ? url.substring(0, hash) : url.replace("{line}", "");
        } else {
            url = url.replace("{line}", String.valueOf(finding.lines().get(0)));
        }
        return url.replace("{path}", path).replace("{class}", className);
    }

    private static String templateOf(Finding finding, List<Artifact> consumers) {
        for (final Artifact artifact : consumers) {
            if (artifact.getName().equals(finding.consumerArtifact()) && artifact.getSourceUrlTemplate() != null
                    && artifact.find(finding.consumerClass()) != null) {
                return artifact.getSourceUrlTemplate();
            }
        }
        return null;
    }
}
