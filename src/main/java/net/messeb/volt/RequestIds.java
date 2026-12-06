package net.messeb.volt;

import java.util.List;
import java.util.UUID;

/** Accepts or generates the request ID configured with {@link Volt#requestIds()}. */
final class RequestIds {
    static final String DEFAULT_HEADER = "X-Request-Id";
    static final int MAX_LENGTH = 128;

    private static final String SYMBOLS = "-_.:+/=@";

    private RequestIds() {
    }

    /**
     * Returns the single incoming ID if it is safe to echo and log, or a new random UUID.
     * Missing, empty, repeated, overlong, or otherwise unsafe values are replaced.
     */
    static String resolve(List<String> incoming) {
        if (incoming != null && incoming.size() == 1 && acceptable(incoming.getFirst())) {
            return incoming.getFirst();
        }
        return UUID.randomUUID().toString();
    }

    static boolean acceptable(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_LENGTH) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            boolean allowed = character >= 'a' && character <= 'z'
                    || character >= 'A' && character <= 'Z'
                    || character >= '0' && character <= '9'
                    || SYMBOLS.indexOf(character) >= 0;
            if (!allowed) {
                return false;
            }
        }
        return true;
    }
}
