package net.messeb.volt;

import java.time.Duration;
import java.util.Objects;

/**
 * One handled request, as recorded by {@link Volt#requestLog()}.
 *
 * <p>An entry deliberately carries no query string, headers, or client address:
 * query strings can hold credentials such as {@code Auth.query} keys, and client
 * addresses are personal data. The path is the raw, percent-encoded request path,
 * so it cannot contain line breaks, and it is shortened to {@link #MAX_PATH_LENGTH}
 * characters.
 *
 * @param method   the request method, for example {@code GET}
 * @param path     the raw request path without the query string
 * @param status   the response status that was sent
 * @param duration the time from receiving the request to writing the response
 */
public record RequestLog(String method, String path, int status, Duration duration) {
    /** Longest path an entry keeps; longer paths end in {@code ...}. */
    public static final int MAX_PATH_LENGTH = 512;

    private static final String TRUNCATED = "...";

    public RequestLog {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(duration, "duration");
        if (path.length() > MAX_PATH_LENGTH) {
            path = path.substring(0, MAX_PATH_LENGTH - TRUNCATED.length()) + TRUNCATED;
        }
    }

    /** The entry as one log line: {@code GET /users/42 200 3 ms}. */
    @Override
    public String toString() {
        return method + " " + path + " " + status + " " + duration.toMillis() + " ms";
    }
}
