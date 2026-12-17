package bytesearch.analysis;

import java.nio.file.Path;
import java.util.List;

/**
 * Inputs of {@code check-linkage}.
 *
 * @param all             check the whole classpath instead of a change (SPEC §A4.8)
 * @param oldJars         empty to use the target artifact found on the classpath
 * @param index           index file with classpath and platform artifacts; null for none
 * @param targets         artifact names; empty to auto-detect
 * @param ignorePackages  internal or dotted package prefixes not checked as consumers
 * @param outgoing        run the outgoing check (SPEC §A4.4)
 * @param reflection      run the reflection checks (SPEC §A4.6)
 * @param annotations     run the annotation checks (SPEC §A4.11)
 * @param skipUntouched   see {@link AnalysisContext#skipUntouched()}
 */
public record LinkageOptions(boolean all, List<String> newJars, List<String> oldJars, List<String> classpath,
                             Path index, List<String> platform, Path metadata, List<Path> configs,
                             List<String> targets, Path jdk8Rt, List<String> ignorePackages, boolean showPreexisting,
                             boolean showUnknown, boolean outgoing, boolean mixins, boolean reflection,
                             boolean annotations,
                             boolean showDuplicates,
                             boolean skipUntouched) {

    public LinkageOptions {
        newJars = List.copyOf(newJars);
        oldJars = List.copyOf(oldJars);
        classpath = List.copyOf(classpath);
        platform = List.copyOf(platform);
        configs = List.copyOf(configs);
        targets = List.copyOf(targets);
        ignorePackages = List.copyOf(ignorePackages);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder().all(all).newJars(newJars).oldJars(oldJars).classpath(classpath).index(index)
                .platform(platform).metadata(metadata).configs(configs).targets(targets).jdk8Rt(jdk8Rt)
                .ignorePackages(ignorePackages).showPreexisting(showPreexisting).showUnknown(showUnknown)
                .outgoing(outgoing).mixins(mixins).reflection(reflection).annotations(annotations)
                .showDuplicates(showDuplicates)
                .skipUntouched(skipUntouched);
    }

    public static final class Builder {

        private boolean all;
        private List<String> newJars = List.of();
        private List<String> oldJars = List.of();
        private List<String> classpath = List.of();
        private Path index;
        private List<String> platform = List.of();
        private Path metadata;
        private List<Path> configs = List.of();
        private List<String> targets = List.of();
        private Path jdk8Rt;
        private List<String> ignorePackages = List.of();
        private boolean showPreexisting;
        private boolean showUnknown;
        private boolean outgoing = true;
        private boolean mixins;
        private boolean reflection;
        private boolean annotations;
        private boolean showDuplicates;
        private boolean skipUntouched = true;

        public Builder all(boolean value) {
            all = value;
            return this;
        }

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

        public Builder index(Path value) {
            index = value;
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

        public Builder configs(List<Path> value) {
            configs = value;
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

        public Builder showUnknown(boolean value) {
            showUnknown = value;
            return this;
        }

        public Builder outgoing(boolean value) {
            outgoing = value;
            return this;
        }

        public Builder mixins(boolean value) {
            mixins = value;
            return this;
        }

        public Builder reflection(boolean value) {
            reflection = value;
            return this;
        }

        public Builder annotations(boolean value) {
            annotations = value;
            return this;
        }

        public Builder showDuplicates(boolean value) {
            showDuplicates = value;
            return this;
        }

        public Builder skipUntouched(boolean value) {
            skipUntouched = value;
            return this;
        }

        public LinkageOptions build() {
            return new LinkageOptions(all, newJars, oldJars, classpath, index, platform, metadata, configs, targets,
                    jdk8Rt, ignorePackages, showPreexisting, showUnknown, outgoing, mixins, reflection, annotations,
                    showDuplicates, skipUntouched);
        }
    }
}
