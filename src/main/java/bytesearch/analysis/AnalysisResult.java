package bytesearch.analysis;

import bytesearch.report.Finding;

import java.util.List;

/**
 * @param findings    raw findings, not yet deduplicated
 * @param preexisting how many problems already existed before the change
 */
public record AnalysisResult(List<Finding> findings, int preexisting) {
}
