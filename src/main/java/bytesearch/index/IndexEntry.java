package bytesearch.index;

import java.util.Map;

/**
 * One artifact in an index file's table of contents.
 *
 * @param parent      the position of the outer artifact in the table of contents, or -1 for a top-level one;
 *                    outer artifacts always come before the jars nested in them
 * @param sectionSize compressed size of the artifact's section in bytes
 */
public record IndexEntry(Role role, int parent, String fileName, String origin, String sha256, String name,
                         String version, String sourceUrlTemplate, Map<String, String> attributes, int classCount,
                         long sectionSize) {

    public IndexEntry {
        attributes = Map.copyOf(attributes);
    }

    public boolean topLevel() {
        return parent < 0;
    }

    public enum Role {
        CLASSPATH,
        PLATFORM
    }
}
