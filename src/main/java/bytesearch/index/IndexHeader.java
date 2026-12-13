package bytesearch.index;

import bytesearch.metadata.MetadataFile;

import java.util.List;

/**
 * The header of an index file (SPEC §A6.2).
 *
 * @param created        ISO-8601 instant
 * @param label          the metadata file's label, or null
 * @param version        the metadata file's version, or null
 * @param reflectionApis the extra reflection APIs whose facts the index holds, as JSON; reused sections are only
 *                       valid for the same list
 */
public record IndexHeader(int formatVersion, String toolVersion, String created, String label, String version,
                          List<MetadataFile.Missing> missing, String reflectionApis) {

    public IndexHeader {
        missing = List.copyOf(missing);
    }
}
