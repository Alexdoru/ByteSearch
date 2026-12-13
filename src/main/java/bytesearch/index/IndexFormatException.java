package bytesearch.index;

import bytesearch.core.load.UsageException;

/** The index file was written in a format this tool version can't read. */
public final class IndexFormatException extends UsageException {

    private static final long serialVersionUID = 1L;

    public IndexFormatException(String message) {
        super(message);
    }
}
