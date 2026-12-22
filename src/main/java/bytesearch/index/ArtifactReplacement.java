package bytesearch.index;

import bytesearch.core.model.Artifact;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Replaces index artifacts with jars of the same name, in their place, so lookup order stays the same
 * (SPEC §A4.1, §A6.4).
 */
public final class ArtifactReplacement {

    private ArtifactReplacement() {
    }

    /**
     * @param entries the index file's table of contents
     * @param indexed the top-level artifacts of that role read from the index, without the replaced ones
     * @param jars    top-level artifacts parsed from jars; those matching no index artifact are appended
     */
    public static List<Artifact> merge(List<IndexEntry> entries, IndexEntry.Role role, List<Artifact> indexed,
                                       List<Artifact> jars) {
        final Set<String> jarNames = names(jars);
        final List<Artifact> result = new ArrayList<>();
        final Set<Artifact> placed = new LinkedHashSet<>();
        final Iterator<Artifact> fromIndex = indexed.iterator();
        for (final IndexEntry entry : entries) {
            if (!entry.topLevel() || entry.role() != role) {
                continue;
            }
            if (!jarNames.contains(entry.name())) {
                result.add(fromIndex.next());
                continue;
            }
            for (final Artifact jar : jars) {
                if (jar.getName().equals(entry.name()) && placed.add(jar)) {
                    result.add(jar);
                }
            }
        }
        for (final Artifact jar : jars) {
            if (!placed.contains(jar)) {
                result.add(jar);
            }
        }
        return result;
    }

    public static Set<String> names(List<Artifact> tops) {
        final Set<String> names = new LinkedHashSet<>();
        tops.forEach(top -> names.add(top.getName()));
        return names;
    }
}
