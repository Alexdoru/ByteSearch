package bytesearch.core.load;

/** Invalid input given by the user (exit code 2). */
public class UsageException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UsageException(String message) {
        super(message);
    }
}
