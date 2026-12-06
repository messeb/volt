package net.messeb.volt;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Browser security headers that {@link Volt#securityHeaders(SecurityHeaders)} adds to
 * every response, including routing errors, mapped errors, and {@code 500}s.
 *
 * <p>{@link #defaults()} holds headers that are safe for JSON APIs and served pages
 * alike. A response that already sets one of the headers keeps its own value, so a
 * handler can relax a header for one route. Instances are immutable and thread-safe;
 * each method returns a changed copy.
 *
 * <pre>{@code
 * Volt.port(8080).securityHeaders(SecurityHeaders.defaults()
 *     .contentSecurityPolicy("default-src 'self'")
 *     .strictTransportSecurity(Duration.ofDays(365), true));
 * }</pre>
 */
public final class SecurityHeaders {
    private static final Set<String> RESERVED = Set.of("content-length", "transfer-encoding", "connection");

    /** Keyed by the lower-case header name; the value keeps the name as given. */
    private final Map<String, Map.Entry<String, String>> headers;

    private SecurityHeaders(Map<String, Map.Entry<String, String>> headers) {
        this.headers = headers;
    }

    /**
     * Returns the default policy:
     * <ul>
     *   <li>{@code X-Content-Type-Options: nosniff}</li>
     *   <li>{@code X-Frame-Options: DENY}</li>
     *   <li>{@code Referrer-Policy: no-referrer}</li>
     *   <li>{@code Cross-Origin-Opener-Policy: same-origin}</li>
     *   <li>{@code Cross-Origin-Resource-Policy: same-origin}</li>
     * </ul>
     * {@code Content-Security-Policy} and {@code Strict-Transport-Security} are not in
     * the defaults: a policy depends on the pages served, and HSTS only belongs behind
     * TLS. Add them with {@link #contentSecurityPolicy(String)} and
     * {@link #strictTransportSecurity(Duration, boolean)}.
     */
    public static SecurityHeaders defaults() {
        return new SecurityHeaders(Map.of())
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "DENY")
                .header("Referrer-Policy", "no-referrer")
                .header("Cross-Origin-Opener-Policy", "same-origin")
                .header("Cross-Origin-Resource-Policy", "same-origin");
    }

    /** Returns a policy without any headers, to build one header by header. */
    public static SecurityHeaders none() {
        return new SecurityHeaders(Map.of());
    }

    /**
     * Adds or replaces a header. Names are compared without case.
     *
     * @throws IllegalArgumentException if the name is not an HTTP token, the value contains
     *     a control character, or the name is {@code Content-Length},
     *     {@code Transfer-Encoding}, or {@code Connection}
     */
    public SecurityHeaders header(String name, String value) {
        Context.validateHeaderName(name);
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("security header value must not be blank");
        }
        Context.validateHeaderValue(value);
        String key = name.toLowerCase(Locale.ROOT);
        if (RESERVED.contains(key)) {
            throw new IllegalArgumentException(name + " cannot be a security header");
        }
        var updated = new LinkedHashMap<>(headers);
        updated.remove(key);
        updated.put(key, Map.entry(name, value));
        return new SecurityHeaders(Collections.unmodifiableMap(updated));
    }

    /** Removes a header from the policy, if present. Names are compared without case. */
    public SecurityHeaders without(String name) {
        Context.validateHeaderName(name);
        String key = name.toLowerCase(Locale.ROOT);
        if (!headers.containsKey(key)) {
            return this;
        }
        var updated = new LinkedHashMap<>(headers);
        updated.remove(key);
        return new SecurityHeaders(Collections.unmodifiableMap(updated));
    }

    /** Sets {@code Content-Security-Policy}, for example {@code "default-src 'self'"}. */
    public SecurityHeaders contentSecurityPolicy(String policy) {
        return header("Content-Security-Policy", policy);
    }

    /**
     * Sets {@code Strict-Transport-Security: max-age=...}, optionally with
     * {@code includeSubDomains}. Browsers ignore it over plain HTTP, so set it only when
     * clients reach the service through TLS, for example behind a proxy. A zero
     * {@code maxAge} tells browsers to forget an earlier policy.
     *
     * @throws IllegalArgumentException if {@code maxAge} is negative
     */
    public SecurityHeaders strictTransportSecurity(Duration maxAge, boolean includeSubDomains) {
        Objects.requireNonNull(maxAge, "maxAge");
        if (maxAge.isNegative()) {
            throw new IllegalArgumentException("HSTS max-age must not be negative");
        }
        String value = "max-age=" + maxAge.toSeconds() + (includeSubDomains ? "; includeSubDomains" : "");
        return header("Strict-Transport-Security", value);
    }

    /** Returns the headers in the order they were added, keyed by name as given. */
    public Map<String, String> headers() {
        var result = new LinkedHashMap<String, String>();
        headers.values().forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return Collections.unmodifiableMap(result);
    }

    @Override
    public String toString() {
        return "SecurityHeaders" + headers();
    }
}
