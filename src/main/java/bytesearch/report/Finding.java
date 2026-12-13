package bytesearch.report;

import java.util.List;

/**
 * One problem found by an analysis (SPEC §A4.9).
 *
 * @param preexisting  the problem already existed before the change (listed only with --show-preexisting)
 * @param ignored      matched an "ignore" entry of the config file; reported but never counted
 * @param via          how the reference was reached: DIRECT, INVOKEDYNAMIC, CONSTANT_DYNAMIC or LDC; null when
 *                     the finding isn't about a reference
 * @param lines        every line the same problem occurs on, ascending; empty when unknown
 */
public record Finding(Severity severity, FindingCode code, boolean preexisting, boolean ignored, String ignoreReason,
                      String consumerArtifact, String consumerVersion, String consumerClass, String consumerMethod,
                      List<Integer> lines, String sourceFile, String sourceUrl, String targetArtifact,
                      String targetMember, String expectedRuntimeError, String message, String hint, String via) {

    public Finding {
        lines = List.copyOf(lines);
    }

    /** Whether the finding counts towards the verdict and the exit code. */
    public boolean counts() {
        return !preexisting && !ignored;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder()
                .severity(severity).code(code).preexisting(preexisting).ignored(ignored, ignoreReason)
                .consumerArtifact(consumerArtifact).consumerVersion(consumerVersion).consumerClass(consumerClass)
                .consumerMethod(consumerMethod).lines(lines).sourceFile(sourceFile).sourceUrl(sourceUrl)
                .targetArtifact(targetArtifact).targetMember(targetMember)
                .expectedRuntimeError(expectedRuntimeError).message(message).hint(hint).via(via);
    }

    public static final class Builder {

        private Severity severity = Severity.ERROR;
        private FindingCode code;
        private boolean preexisting;
        private boolean ignored;
        private String ignoreReason;
        private String consumerArtifact;
        private String consumerVersion;
        private String consumerClass;
        private String consumerMethod;
        private List<Integer> lines = List.of();
        private String sourceFile;
        private String sourceUrl;
        private String targetArtifact;
        private String targetMember;
        private String expectedRuntimeError;
        private String message;
        private String hint;
        private String via;

        public Builder severity(Severity value) {
            severity = value;
            return this;
        }

        public Builder code(FindingCode value) {
            code = value;
            return this;
        }

        public Builder preexisting(boolean value) {
            preexisting = value;
            return this;
        }

        public Builder ignored(boolean value, String reason) {
            ignored = value;
            ignoreReason = reason;
            return this;
        }

        public Builder consumerArtifact(String value) {
            consumerArtifact = value;
            return this;
        }

        public Builder consumerVersion(String value) {
            consumerVersion = value;
            return this;
        }

        public Builder consumerClass(String value) {
            consumerClass = value;
            return this;
        }

        public Builder consumerMethod(String value) {
            consumerMethod = value;
            return this;
        }

        public Builder lines(List<Integer> value) {
            lines = value;
            return this;
        }

        public Builder sourceFile(String value) {
            sourceFile = value;
            return this;
        }

        public Builder sourceUrl(String value) {
            sourceUrl = value;
            return this;
        }

        public Builder targetArtifact(String value) {
            targetArtifact = value;
            return this;
        }

        public Builder targetMember(String value) {
            targetMember = value;
            return this;
        }

        public Builder expectedRuntimeError(String value) {
            expectedRuntimeError = value;
            return this;
        }

        public Builder message(String value) {
            message = value;
            return this;
        }

        public Builder hint(String value) {
            hint = value;
            return this;
        }

        public Builder via(String value) {
            via = value;
            return this;
        }

        public Finding build() {
            return new Finding(severity, code, preexisting, ignored, ignoreReason, consumerArtifact, consumerVersion,
                    consumerClass, consumerMethod, lines, sourceFile, sourceUrl, targetArtifact, targetMember,
                    expectedRuntimeError, message, hint, via);
        }
    }
}
