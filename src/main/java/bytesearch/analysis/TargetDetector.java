package bytesearch.analysis;

import bytesearch.core.load.UsageException;
import bytesearch.core.model.Artifact;
import bytesearch.core.model.ClassInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Finds the classpath artifacts that the --new jars replace (SPEC §A4.1). */
final class TargetDetector {

    private TargetDetector() {
    }

    /**
     * @param newJars   top-level --new artifacts
     * @param classpath top-level classpath artifacts
     * @param names     --target names; empty to auto-detect
     * @return the classpath artifacts to remove, nested ones included
     */
    static List<Artifact> detect(List<Artifact> newJars, List<Artifact> classpath, List<String> names) {
        final Set<Artifact> result = new LinkedHashSet<>();
        if (!names.isEmpty()) {
            for (final String name : names) {
                boolean found = false;
                for (final Artifact top : classpath) {
                    for (final Artifact artifact : top.withDescendants()) {
                        if (artifact.getName().equals(name)) {
                            result.addAll(artifact.withDescendants());
                            found = true;
                        }
                    }
                }
                if (!found) {
                    throw new UsageException("--target " + name + ": no classpath artifact has that name");
                }
            }
            return List.copyOf(result);
        }
        for (final Artifact newJar : newJars) {
            final Set<String> newNames = classNames(newJar);
            if (newNames.isEmpty()) {
                throw new UsageException("--new " + newJar.getOrigin() + " contains no classes");
            }
            Artifact best = null;
            int bestOverlap = 0;
            for (final Artifact candidate : classpath) {
                int overlap = 0;
                for (final String name : classNames(candidate)) {
                    if (newNames.contains(name)) {
                        overlap++;
                    }
                }
                if (overlap > bestOverlap) {
                    best = candidate;
                    bestOverlap = overlap;
                }
            }
            if (best == null || bestOverlap * 2 < newNames.size()) {
                throw new UsageException("Cannot detect which classpath artifact " + newJar.getOrigin()
                        + " replaces" + (best == null ? "" : " (best match " + best.getOrigin() + " shares "
                        + bestOverlap + " of " + newNames.size() + " classes)")
                        + "; pass --target <name>");
            }
            result.addAll(best.withDescendants());
        }
        return List.copyOf(result);
    }

    private static Set<String> classNames(Artifact top) {
        final Set<String> names = new HashSet<>();
        for (final Artifact artifact : top.withDescendants()) {
            for (final ClassInfo info : artifact.classes()) {
                names.add(info.getName());
            }
        }
        return names;
    }

    static List<Artifact> flatten(List<Artifact> tops) {
        final List<Artifact> result = new ArrayList<>();
        for (final Artifact top : tops) {
            result.addAll(top.withDescendants());
        }
        return result;
    }
}
