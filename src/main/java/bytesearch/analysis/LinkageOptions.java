package bytesearch.analysis;

import java.nio.file.Path;
import java.util.List;

/**
 * Inputs of {@code check-linkage-errors}.
 *
 * @param oldJars         empty to use the target artifact found on the classpath
 * @param targets         artifact names; empty to auto-detect
 * @param ignorePackages  internal or dotted package prefixes not checked as consumers
 * @param skipUntouched   see {@link AnalysisContext#skipUntouched()}
 */
public record LinkageOptions(List<String> newJars, List<String> oldJars, List<String> classpath,
                             List<String> platform, Path metadata, List<String> targets, Path jdk8Rt,
                             List<String> ignorePackages, boolean showPreexisting, boolean verbose,
                             boolean skipUntouched) {

    public LinkageOptions {
        newJars = List.copyOf(newJars);
        oldJars = List.copyOf(oldJars);
        classpath = List.copyOf(classpath);
        platform = List.copyOf(platform);
        targets = List.copyOf(targets);
        ignorePackages = List.copyOf(ignorePackages);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private List<String> newJars = List.of();
        private List<String> oldJars = List.of();
        private List<String> classpath = List.of();
        private List<String> platform = List.of();
        private Path metadata;
        private List<String> targets = List.of();
        private Path jdk8Rt;
        private List<String> ignorePackages = List.of();
        private boolean showPreexisting;
        private boolean verbose;
        private boolean skipUntouched = true;

        public Builder newJars(List<String> value) {
            newJars = value;
            return this;
        }

        public Builder oldJars(List<String> value) {
            oldJars = value;
            return this;
        }

        public Builder classpath(List<String> value) {
            classpath = value;
            return this;
        }

        public Builder platform(List<String> value) {
            platform = value;
            return this;
        }

        public Builder metadata(Path value) {
            metadata = value;
            return this;
        }

        public Builder targets(List<String> value) {
            targets = value;
            return this;
        }

        public Builder jdk8Rt(Path value) {
            jdk8Rt = value;
            return this;
        }

        public Builder ignorePackages(List<String> value) {
            ignorePackages = value;
            return this;
        }

        public Builder showPreexisting(boolean value) {
            showPreexisting = value;
            return this;
        }

        public Builder verbose(boolean value) {
            verbose = value;
            return this;
        }

        public Builder skipUntouched(boolean value) {
            skipUntouched = value;
            return this;
        }

        public LinkageOptions build() {
            return new LinkageOptions(newJars, oldJars, classpath, platform, metadata, targets, jdk8Rt,
                    ignorePackages, showPreexisting, verbose, skipUntouched);
        }
    }
}
