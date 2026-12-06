package net.messeb.volt;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * A response cookie for {@link Context#cookie(Cookie)} and
 * {@link Context#clearCookie(Cookie)}.
 *
 * <p>The defaults are secure for session cookies: {@code Path=/}, {@code HttpOnly},
 * and {@code SameSite=Lax}. {@code Secure} is opt-in because plain-HTTP development
 * servers would otherwise lose the cookie; turn it on behind TLS. Instances are
 * immutable and thread-safe; each method returns a changed copy.
 *
 * <pre>{@code
 * ctx.cookie(Cookie.of("session", sessionId)
 *     .secure(true)
 *     .maxAge(Duration.ofHours(8)));
 * }</pre>
 *
 * <p>Names must be HTTP tokens and values RFC 6265 cookie octets: no spaces, quotes,
 * commas, semicolons, backslashes, or control characters. Encode other data (for
 * example with Base64 URL encoding) before setting it. Name and value together are
 * limited to {@value #MAX_NAME_AND_VALUE_BYTES} bytes, the size every browser must
 * accept. The {@code __Secure-} and {@code __Host-} name prefixes are enforced when
 * the cookie is written. Error messages name the cookie but never contain its value.
 */
public final class Cookie {
    /** The largest accepted name plus value, in bytes (RFC 6265 section 6.1). */
    public static final int MAX_NAME_AND_VALUE_BYTES = 4096;

    /** The {@code SameSite} attribute. */
    public enum SameSite {
        /** Sent only with same-site requests. */
        STRICT("Strict"),
        /** Sent with same-site requests and top-level cross-site navigations. */
        LAX("Lax"),
        /** Sent with every request; requires {@link Cookie#secure(boolean) Secure}. */
        NONE("None");

        private final String attribute;

        SameSite(String attribute) {
            this.attribute = attribute;
        }

        String attribute() {
            return attribute;
        }
    }

    private final String name;
    private final String value;
    private final String path;
    private final String domain;
    private final Duration maxAge;
    private final boolean secure;
    private final boolean httpOnly;
    private final SameSite sameSite;

    private Cookie(String name, String value, String path, String domain, Duration maxAge,
                   boolean secure, boolean httpOnly, SameSite sameSite) {
        this.name = name;
        this.value = value;
        this.path = path;
        this.domain = domain;
        this.maxAge = maxAge;
        this.secure = secure;
        this.httpOnly = httpOnly;
        this.sameSite = sameSite;
    }

    /**
     * Returns a cookie with {@code Path=/}, {@code HttpOnly}, {@code SameSite=Lax}, no
     * {@code Domain}, no {@code Max-Age} (a session cookie), and no {@code Secure}.
     *
     * @throws IllegalArgumentException if the name is not a token, the value holds a
     *     character outside the cookie octets, or both together exceed the size limit
     */
    public static Cookie of(String name, String value) {
        validateName(name);
        validateValue(name, value);
        return new Cookie(name, value, "/", null, null, false, true, SameSite.LAX);
    }

    /** Returns a copy with the given {@code Path}; {@code null} leaves it out. */
    public Cookie path(String path) {
        if (path != null) {
            validateAttribute(path, "path");
            if (!path.startsWith("/")) {
                throw new IllegalArgumentException("cookie path must start with '/'");
            }
        }
        return new Cookie(name, value, path, domain, maxAge, secure, httpOnly, sameSite);
    }

    /**
     * Returns a copy with the given {@code Domain} (letters, digits, dots, and hyphens);
     * {@code null} leaves it out, so only the host that set the cookie receives it.
     */
    public Cookie domain(String domain) {
        if (domain != null) {
            if (domain.isEmpty() || !domain.chars().allMatch(character -> character <= 0x7f
                    && (Character.isLetterOrDigit(character) || character == '.' || character == '-'))) {
                throw new IllegalArgumentException("cookie domain must be a host name");
            }
        }
        return new Cookie(name, value, path, domain, maxAge, secure, httpOnly, sameSite);
    }

    /**
     * Returns a copy with the given {@code Max-Age}, in whole seconds; {@code null}
     * makes it a session cookie.
     *
     * @throws IllegalArgumentException if the duration is negative
     */
    public Cookie maxAge(Duration maxAge) {
        if (maxAge != null && maxAge.isNegative()) {
            throw new IllegalArgumentException("cookie max age must not be negative");
        }
        return new Cookie(name, value, path, domain, maxAge, secure, httpOnly, sameSite);
    }

    /** Returns a copy with {@code Secure} on or off. */
    public Cookie secure(boolean secure) {
        return new Cookie(name, value, path, domain, maxAge, secure, httpOnly, sameSite);
    }

    /** Returns a copy with {@code HttpOnly} on or off. It is on by default. */
    public Cookie httpOnly(boolean httpOnly) {
        return new Cookie(name, value, path, domain, maxAge, secure, httpOnly, sameSite);
    }

    /**
     * Returns a copy with the given {@code SameSite}; {@code null} leaves the attribute
     * out, and browsers then treat the cookie as {@code Lax}.
     */
    public Cookie sameSite(SameSite sameSite) {
        return new Cookie(name, value, path, domain, maxAge, secure, httpOnly, sameSite);
    }

    public String name() {
        return name;
    }

    public String value() {
        return value;
    }

    public String path() {
        return path;
    }

    public String domain() {
        return domain;
    }

    public Duration maxAge() {
        return maxAge;
    }

    public boolean secure() {
        return secure;
    }

    public boolean httpOnly() {
        return httpOnly;
    }

    public SameSite sameSite() {
        return sameSite;
    }

    /**
     * Returns the {@code Set-Cookie} header value.
     *
     * @throws IllegalStateException if {@code SameSite=None} lacks {@code Secure}, or
     *     the name prefix rules for {@code __Secure-} or {@code __Host-} are broken
     */
    public String toSetCookieHeader() {
        return header(value, maxAge);
    }

    /** The {@code Set-Cookie} value that deletes this cookie: empty value, {@code Max-Age=0}. */
    String toClearHeader() {
        return header("", Duration.ZERO);
    }

    private String header(String headerValue, Duration headerMaxAge) {
        checkRules();
        var builder = new StringBuilder(name).append('=').append(headerValue);
        if (path != null) {
            builder.append("; Path=").append(path);
        }
        if (domain != null) {
            builder.append("; Domain=").append(domain);
        }
        if (headerMaxAge != null) {
            builder.append("; Max-Age=").append(headerMaxAge.getSeconds());
        }
        if (secure) {
            builder.append("; Secure");
        }
        if (httpOnly) {
            builder.append("; HttpOnly");
        }
        if (sameSite != null) {
            builder.append("; SameSite=").append(sameSite.attribute());
        }
        return builder.toString();
    }

    private void checkRules() {
        if (sameSite == SameSite.NONE && !secure) {
            throw new IllegalStateException("cookie " + name + ": SameSite=None requires Secure");
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.startsWith("__secure-") && !secure) {
            throw new IllegalStateException("cookie " + name + ": the __Secure- prefix requires Secure");
        }
        if (lower.startsWith("__host-") && (!secure || !"/".equals(path) || domain != null)) {
            throw new IllegalStateException(
                    "cookie " + name + ": the __Host- prefix requires Secure, Path=/, and no Domain");
        }
    }

    @Override
    public String toString() {
        // Never include the value: it is often a session ID or token.
        return "Cookie[" + name + "]";
    }

    static void validateName(String name) {
        Objects.requireNonNull(name, "cookie name");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("cookie name must not be empty");
        }
        if (!isToken(name)) {
            throw new IllegalArgumentException("cookie name is not a valid HTTP token");
        }
    }

    static boolean isToken(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            boolean token = character <= 0x7f && (Character.isLetterOrDigit(character)
                    || "!#$%&'*+-.^_`|~".indexOf(character) >= 0);
            if (!token) {
                return false;
            }
        }
        return !value.isEmpty();
    }

    static boolean isCookieOctets(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            boolean octet = character == 0x21
                    || character >= 0x23 && character <= 0x2b
                    || character >= 0x2d && character <= 0x3a
                    || character >= 0x3c && character <= 0x5b
                    || character >= 0x5d && character <= 0x7e;
            if (!octet) {
                return false;
            }
        }
        return true;
    }

    private static void validateValue(String name, String value) {
        Objects.requireNonNull(value, "cookie value");
        if (!isCookieOctets(value)) {
            throw new IllegalArgumentException("cookie " + name + ": value contains an invalid character");
        }
        if (name.getBytes(StandardCharsets.US_ASCII).length + value.length() > MAX_NAME_AND_VALUE_BYTES) {
            throw new IllegalArgumentException(
                    "cookie " + name + ": name and value exceed " + MAX_NAME_AND_VALUE_BYTES + " bytes");
        }
    }

    private static void validateAttribute(String attribute, String subject) {
        for (int index = 0; index < attribute.length(); index++) {
            char character = attribute.charAt(index);
            if (character < 0x20 || character >= 0x7f || character == ';') {
                throw new IllegalArgumentException("cookie " + subject + " contains an invalid character");
            }
        }
    }
}
