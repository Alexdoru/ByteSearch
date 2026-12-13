package bytesearch.analysis;

import bytesearch.report.Finding;

import java.util.List;

/**
 * @param findings    raw findings, not yet deduplicated
 * @param preexisting how many problems already existed before the change
 * @param unknown     how many references or mixins couldn't be decided (--all mode)
 */
public record AnalysisResult(List<Finding> findings, int preexisting, int unknown) {

    public static AnalysisResult of(List<Finding> findings) {
        return new AnalysisResult(findings, 0, 0);
    }
}
