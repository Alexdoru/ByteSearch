package bytesearch.index;

/** The index file's contents don't decode; reported to the user as an unreadable index file. */
final class IndexCorruptException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    IndexCorruptException(String message) {
        super(message);
    }
}
