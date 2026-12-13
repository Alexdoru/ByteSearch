package bytesearch.index;

import java.util.List;

/** What an index file holds, without its classes: header, table of contents and file size. */
public record IndexSummary(IndexHeader header, List<IndexEntry> entries, long fileSize) {

    public IndexSummary {
        entries = List.copyOf(entries);
    }
}
