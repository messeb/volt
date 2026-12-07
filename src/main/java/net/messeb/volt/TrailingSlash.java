package net.messeb.volt;

/**
 * What Volt does with a request path that ends in {@code /} when no route matches it
 * as is, but a route matches it without the slash. Set it with
 * {@link Volt#trailingSlash(TrailingSlash)}.
 *
 * <p>Only one trailing slash is considered: {@code /users/} can reach {@code /users},
 * {@code /users//} cannot. A route that matches the path as is always wins, so static
 * files still answer {@code /assets/} with {@code index.html}. Outside {@link #STRICT},
 * a path parameter never matches the empty segment after the trailing slash, so
 * {@code /users/} reaches {@code /users} instead of {@code /users/{id}} with an empty
 * {@code id}.
 */
public enum TrailingSlash {
    /** {@code /users/} and {@code /users} are different paths. The default. */
    STRICT,

    /**
     * Answers {@code /users/} with {@code 308 Permanent Redirect} to {@code /users},
     * keeping the query string. A {@code 308} keeps the method and body, so a
     * {@code POST} is repeated as a {@code POST}. Before filters run first, as for a
     * {@code 404}, so CORS headers reach the redirect; no route handler runs for the
     * slashed path. A path whose target would start with {@code //} or {@code /\} is
     * never redirected, because browsers read that as another host; it stays {@code 404}.
     */
    REDIRECT,

    /**
     * Routes {@code /users/} as {@code /users}, like Express's default. Before and after
     * filters see the same path as the route, so a filter on {@code /admin} also runs for
     * {@code /admin/}. {@link Context#requestPath()} and the request log still show the
     * path as sent.
     */
    IGNORE
}
