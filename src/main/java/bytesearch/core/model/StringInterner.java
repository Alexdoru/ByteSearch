package bytesearch.core.model;

import java.util.concurrent.ConcurrentHashMap;

public final class StringInterner {

    private static final ConcurrentHashMap<String, String> POOL = new ConcurrentHashMap<>();

    private StringInterner() {
    }

    public static String intern(String value) {
        if (value == null) {
            return null;
        }
        final String existing = POOL.putIfAbsent(value, value);
        return existing != null ? existing : value;
    }
}
