package bytesearch.core.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds an artifact's string pool. Not thread-safe: one artifact is parsed by one thread.
 */
public final class StringPool {

    private final Map<String, Integer> indexes = new HashMap<>();
    private final List<String> values = new ArrayList<>();

    public int index(String value) {
        if (value == null) {
            return -1;
        }
        final Integer existing = indexes.get(value);
        if (existing != null) {
            return existing;
        }
        final int index = values.size();
        values.add(StringInterner.intern(value));
        indexes.put(value, index);
        return index;
    }

    public String[] toArray() {
        return values.toArray(String[]::new);
    }
}
