package bytesearch.index;

import bytesearch.core.model.Artifact;

import java.util.List;

/**
 * The contents of an index file as model objects.
 *
 * @param classpath top-level classpath artifacts in index order; nested ones are their children
 * @param platform  top-level platform artifacts in index order
 */
public record IndexData(IndexHeader header, List<Artifact> classpath, List<Artifact> platform) {

    public IndexData {
        classpath = List.copyOf(classpath);
        platform = List.copyOf(platform);
    }
}
