package bytesearch.analysis;

import bytesearch.core.model.Artifact;
import bytesearch.core.resolve.ReferenceEvaluator;
import bytesearch.core.world.World;
import bytesearch.mixin.MixinRegistry;

import java.util.List;

/**
 * Everything an analysis gets.
 *
 * @param wholeClasspath  --all mode: {@code newWorld} is the one world, {@code oldWorld} and the targets are absent
 * @param consumers       classpath artifacts outside the target (all of them in --all mode), nested ones included
 * @param ignoredPackages internal-name prefixes of classes that are not checked as consumers
 * @param targetName      display name of the changed artifact; null in --all mode
 * @param skipUntouched   skip the NEW evaluation of references whose OLD evaluation touched no target class
 *                        (provably identical); off only to test that equivalence
 */
public record AnalysisContext(boolean wholeClasspath, World oldWorld, World newWorld,
                              ReferenceEvaluator oldEvaluator, ReferenceEvaluator newEvaluator,
                              List<Artifact> consumers, List<Artifact> oldTarget, List<Artifact> newTarget,
                              List<String> ignoredPackages, String targetName, boolean showPreexisting,
                              boolean showUnknown, boolean skipUntouched, boolean outgoing, boolean mixins,
                              MixinRegistry mixinRegistry) {

    public boolean isIgnored(String className) {
        for (final String prefix : ignoredPackages) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    public boolean isTargetClass(String className) {
        return !wholeClasspath && newWorld.getTargetNames().contains(className);
    }
}
