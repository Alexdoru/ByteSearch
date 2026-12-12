package bytesearch.analysis;

import bytesearch.core.model.Artifact;
import bytesearch.core.world.World;

import java.util.List;

/**
 * @param consumers        classpath artifacts outside the target, nested ones included
 * @param ignoredPackages  internal-name prefixes of classes that are not checked as consumers
 * @param targetName       display name of the changed artifact
 * @param skipUntouched    skip the NEW evaluation of references whose OLD evaluation touched no target class
 *                         (provably identical); off only to test that equivalence
 */
public record AnalysisContext(World oldWorld, World newWorld, List<Artifact> consumers, List<String> ignoredPackages,
                              String targetName, boolean showPreexisting, boolean skipUntouched) {

    public boolean isIgnored(String className) {
        for (final String prefix : ignoredPackages) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
