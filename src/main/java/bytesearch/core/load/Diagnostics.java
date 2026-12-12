package bytesearch.core.load;

import java.util.ArrayList;
import java.util.List;

/** Thread-safe collector of warnings that don't stop a run (unparseable classes, unmatched metadata, ...). */
public final class Diagnostics {

    private final List<String> warnings = new ArrayList<>();

    public synchronized void warn(String message) {
        warnings.add(message);
    }

    public synchronized List<String> warnings() {
        return List.copyOf(warnings);
    }
}
