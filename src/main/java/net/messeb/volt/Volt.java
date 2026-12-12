package net.messeb.volt;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class Volt implements AutoCloseable {
    private static final int DEFAULT_PORT = 8080;
    private static final long DEFAULT_MAX_BODY_SIZE = 1_048_576;
    private static final int DEFAULT_MAX_HEADER_COUNT = 100;
    private static final long DEFAULT_MAX_HEADER_BYTES = 65_536;
    private static final Duration DEFAULT_SHUTDOWN_GRACE = Duration.ofSeconds(5);
    private static final System.Logger LOGGER = System.getLogger(Volt.class.getName());
    private static final System.Logger REQUEST_LOGGER = System.getLogger(RequestLog.class.getName());
    private static final Consumer<RequestLog> SYSTEM_REQUEST_LOG =
            entry -> REQUEST_LOGGER.log(System.Logger.Level.INFO, entry.toString());
    private static final Comparator<RouteCandidate> ROUTE_SPECIFICITY = (first, second) -> {
        int specificity = first.route().pattern().compareSpecificity(second.route().pattern());
        return specificity != 0
                ? specificity
                : Long.compare(second.route().index(), first.route().index());
    };

    private final int configuredPort;
    private final Object lifecycleLock = new Object();
    private final Object routeLock = new Object();
    private final Object filterLock = new Object();
    private final Object optionLock = new Object();
    private final Object exceptionLock = new Object();
    private final Object inFlightLock = new Object();
    private volatile List<Route> routes = List.of();
    private volatile List<Route> activeRoutes = List.of();
    private volatile List<Filter> beforeFilters = List.of();
    private volatile List<Filter> afterFilters = List.of();
    private volatile List<Cors> corsPolicies = List.of();
    private volatile List<RouteOption> defaultRouteOptions = List.of();
    private volatile List<MapperRegistration<?>> exceptionMappers = List.of();
    private volatile long maxBodySize = DEFAULT_MAX_BODY_SIZE;
    private volatile int maxHeaderCount = DEFAULT_MAX_HEADER_COUNT;
    private volatile long maxHeaderBytes = DEFAULT_MAX_HEADER_BYTES;
    private volatile JsonCodec jsonCodec = JsonCodec.defaultCodec();
    private volatile boolean installShutdownHook = true;
    private volatile Consumer<? super RequestLog> requestLogSink;
    private volatile List<Map.Entry<String, String>> securityHeaders = List.of();
    private volatile String requestIdHeader;
    private volatile boolean etags;
    private volatile int compressionMinimumBytes = -1;
    private volatile TrailingSlash trailingSlash = TrailingSlash.STRICT;
    private volatile State state = State.NEW;
    private volatile HttpServer transport;
    private ExecutorService executor;
    private Thread shutdownHook;
    private long nextRouteIndex;
    private int inFlightRequests;

    private Volt(int port) {
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("port must be between 0 and 65535");
        }
        configuredPort = port;
    }

    public static Volt create() {
        return create(DEFAULT_PORT);
    }

    public static Volt create(int port) {
        return new Volt(port);
    }

    public static Volt port(int port) {
        return create(port);
    }

    public Volt maxBodySize(long bytes) {
        if (bytes < 0 || bytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("maximum body size must be between 0 and " + Integer.MAX_VALUE);
        }
        synchronized (lifecycleLock) {
            requireNew("maximum body size");
            maxBodySize = bytes;
        }
        return this;
    }

    public Volt maxRequestHeaders(int count, long bytes) {
        if (count < 1) {
            throw new IllegalArgumentException("maximum header count must be positive");
        }
        if (bytes < 1) {
            throw new IllegalArgumentException("maximum header bytes must be positive");
        }
        synchronized (lifecycleLock) {
            requireNew("request header limits");
            maxHeaderCount = count;
            maxHeaderBytes = bytes;
        }
        return this;
    }

    public Volt jsonCodec(JsonCodec codec) {
        Objects.requireNonNull(codec, "codec");
        synchronized (lifecycleLock) {
            requireNew("JSON codec");
            jsonCodec = codec;
        }
        return this;
    }

    /**
     * Logs one line per handled request, such as {@code GET /users/42 200 3 ms},
     * through the {@code System.Logger} named {@code net.messeb.volt.RequestLog}
     * at level {@code INFO}. See {@link RequestLog} for what an entry leaves out.
     */
    public Volt requestLog() {
        return requestLog(SYSTEM_REQUEST_LOG);
    }

    /**
     * Passes a {@link RequestLog} for every handled request to {@code sink}, after
     * the response is written. The sink is shared by concurrent requests and must
     * be thread-safe. If it throws, the failure is logged and the request is not
     * affected.
     */
    public Volt requestLog(Consumer<? super RequestLog> sink) {
        Objects.requireNonNull(sink, "sink");
        synchronized (lifecycleLock) {
            requireNew("request log");
            requestLogSink = sink;
        }
        return this;
    }

    /**
     * Gives every request an ID in the {@code X-Request-Id} header. See
     * {@link #requestIds(String)}.
     */
    public Volt requestIds() {
        return requestIds(RequestIds.DEFAULT_HEADER);
    }

    /**
     * Gives every request an ID, read from or generated for {@code headerName}.
     *
     * <p>A single incoming value of 1 to 128 characters from {@code A-Z a-z 0-9}
     * and {@code - _ . : + / = @} is kept, so a proxy's ID carries through. Any
     * other value, including a missing, empty, repeated, or overlong one, is
     * replaced by a random UUID. The ID is available as {@link Context#requestId()},
     * is sent back in {@code headerName} on every response, including errors, and
     * ends the line written by {@link #requestLog()}.
     */
    public Volt requestIds(String headerName) {
        Context.validateHeaderName(headerName);
        synchronized (lifecycleLock) {
            requireNew("request IDs");
            requestIdHeader = headerName;
        }
        return this;
    }

    /**
     * Adds {@link SecurityHeaders#defaults()} to every response. See
     * {@link #securityHeaders(SecurityHeaders)}.
     */
    public Volt securityHeaders() {
        return securityHeaders(SecurityHeaders.defaults());
    }

    /**
     * Adds the headers of {@code policy} to every response, including {@code 404},
     * {@code 405}, {@code 431}, mapped errors, {@code 500}, static files, and
     * {@code 304}. A response that already sets one of the headers, from a handler,
     * middleware, or exception mapper, keeps its own value. A later call replaces
     * the policy.
     */
    public Volt securityHeaders(SecurityHeaders policy) {
        Objects.requireNonNull(policy, "policy");
        List<Map.Entry<String, String>> headers = policy.headers().entrySet().stream()
                .map(entry -> Map.entry(entry.getKey(), entry.getValue()))
                .toList();
        synchronized (lifecycleLock) {
            requireNew("security headers");
            securityHeaders = headers;
        }
        return this;
    }

    /**
     * Adds a weak {@code ETag} to {@code 200} responses to {@code GET} and {@code HEAD}
     * whose body is held in memory ({@code text}, {@code html}, {@code json},
     * {@code bytes}, {@code empty}), and answers a matching {@code If-None-Match} with
     * {@code 304} and no body.
     *
     * <p>The tag is {@code W/"<length>-<hash>"}, from the length of the body and the
     * first 128 bits of its SHA-256 digest, so it reveals nothing the body does not. A
     * handler that sets its own valid {@code ETag}, such as a version number, keeps it,
     * and that tag is compared instead; no hash is computed then. Comparison is weak
     * (RFC 9110 section 13.1.2), {@code *} matches, and a malformed {@code If-None-Match}
     * never matches. A {@code 304} keeps the other response headers, such as
     * {@code Cache-Control}, {@code Set-Cookie}, request IDs, and security headers, but
     * drops {@code Content-Type}. Static files and class path resources keep their own
     * {@code Last-Modified} handling; errors, redirects, and other methods are not
     * touched. Off by default.
     */
    public Volt etags() {
        synchronized (lifecycleLock) {
            requireNew("ETags");
            etags = true;
        }
        return this;
    }

    /**
     * Compresses response bodies of 1024 bytes or more with gzip. See
     * {@link #compression(int)}.
     */
    public Volt compression() {
        return compression(Compression.DEFAULT_MINIMUM_BYTES);
    }

    /**
     * Compresses response bodies held in memory ({@code text}, {@code html},
     * {@code json}, {@code bytes}), static files, and class path resources with gzip
     * when the request's {@code Accept-Encoding}
     * accepts it, the body has at least {@code minimumBytes} bytes, and its
     * {@code Content-Type} is text, JSON, XML, JavaScript, or SVG. Any status with a
     * body qualifies, error responses included.
     *
     * <p>{@code Accept-Encoding} is parsed strictly (RFC 9110 section 12.5.3): an explicit
     * {@code gzip;q=0} refuses even when {@code *} is accepted, and a malformed field
     * means no compression. Whenever a response could have been compressed, it gets
     * {@code Vary: Accept-Encoding}, so shared caches keep the encodings apart. A
     * response is sent as is when the handler sets {@code Content-Encoding} or
     * {@code Cache-Control: no-transform}, when its body is empty, or when gzip would
     * not make it smaller. A strong {@code ETag} becomes weak when the body is
     * compressed, because the bytes differ. Request bodies are never decompressed.
     *
     * <p>Static files and class path resources of the same types and size are gzipped
     * while they stream, with bounded memory, so they are sent without
     * {@code Content-Length}; {@code HEAD} answers with the same headers, and
     * {@code 304} stays bodyless. A streamed body cannot be compared with its gzip size
     * first, so an incompressible file of a text type can grow slightly. A class path
     * resource whose length is unknown is sent as is.
     *
     * <p>Compressing a response that reflects request input next to a secret, such as
     * a CSRF token, can leak the secret through the response size (BREACH). Send such
     * responses with {@code Cache-Control: no-transform}. Off by default; a later call
     * replaces the minimum.
     *
     * @param minimumBytes the smallest body to compress, {@code 0} or more
     * @throws IllegalArgumentException if {@code minimumBytes} is negative
     */
    public Volt compression(int minimumBytes) {
        if (minimumBytes < 0) {
            throw new IllegalArgumentException("minimum compressed body size must not be negative");
        }
        synchronized (lifecycleLock) {
            requireNew("compression");
            compressionMinimumBytes = minimumBytes;
        }
        return this;
    }

    /**
     * Sets what happens to a request path that ends in {@code /} when no route matches it
     * but a route matches it without the slash: {@link TrailingSlash#STRICT} answers
     * {@code 404} (the default), {@link TrailingSlash#REDIRECT} answers {@code 308} to the
     * path without the slash, and {@link TrailingSlash#IGNORE} routes it as that path. A
     * later call replaces the mode.
     *
     * @param mode the trailing slash mode
     * @throws NullPointerException if {@code mode} is {@code null}
     * @throws IllegalStateException after {@link #start()}
     */
    public Volt trailingSlash(TrailingSlash mode) {
        Objects.requireNonNull(mode, "mode");
        synchronized (lifecycleLock) {
            requireNew("trailing slash handling");
            trailingSlash = mode;
        }
        return this;
    }

    public Volt shutdownHook(boolean enabled) {
        synchronized (lifecycleLock) {
            requireNew("shutdown hook configuration");
            installShutdownHook = enabled;
        }
        return this;
    }

    public Volt routeOption(RouteOption option) {
        RouteOption checked = validateOption(option);
        synchronized (lifecycleLock) {
            requireNew("route options");
            synchronized (optionLock) {
                var updated = new ArrayList<>(defaultRouteOptions);
                updated.removeIf(existing -> existing.key().equals(checked.key()));
                updated.add(checked);
                defaultRouteOptions = List.copyOf(updated);
            }
        }
        return this;
    }

    public Volt apiKey(Predicate<String> validator) {
        return routeOption(Auth.apiKey(validator));
    }

    public Volt apiKey(String headerName, Predicate<String> validator) {
        return routeOption(Auth.apiKey(headerName, validator));
    }

    public Volt apiKeyQuery(String parameterName, Predicate<String> validator) {
        return routeOption(Auth.query(parameterName, validator));
    }

    public Volt bearerAuth(Predicate<String> validator) {
        return routeOption(Auth.bearer(validator));
    }

    public Volt cors(Cors cors) {
        Objects.requireNonNull(cors, "cors");
        Filter filter = new Filter(PathPattern.compile("/*"), cors::apply);
        synchronized (lifecycleLock) {
            requireNew("CORS configuration");
            synchronized (filterLock) {
                var updatedPolicies = new ArrayList<>(corsPolicies);
                updatedPolicies.add(cors);
                corsPolicies = List.copyOf(updatedPolicies);

                var updatedFilters = new ArrayList<>(beforeFilters);
                updatedFilters.add(filter);
                beforeFilters = List.copyOf(updatedFilters);
            }
        }
        return this;
    }

    public Volt get(String path, Handler handler, RouteOption... options) {
        return route(HttpMethod.GET, path, handler, options);
    }

    public Volt post(String path, Handler handler, RouteOption... options) {
        return route(HttpMethod.POST, path, handler, options);
    }

    public Volt put(String path, Handler handler, RouteOption... options) {
        return route(HttpMethod.PUT, path, handler, options);
    }

    public Volt delete(String path, Handler handler, RouteOption... options) {
        return route(HttpMethod.DELETE, path, handler, options);
    }

    public Volt patch(String path, Handler handler, RouteOption... options) {
        return route(HttpMethod.PATCH, path, handler, options);
    }

    public Volt head(String path, Handler handler, RouteOption... options) {
        return route(HttpMethod.HEAD, path, handler, options);
    }

    public Volt options(String path, Handler handler, RouteOption... options) {
        return route(HttpMethod.OPTIONS, path, handler, options);
    }

    public Volt route(HttpMethod method, String path, Handler handler, RouteOption... options) {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(handler, "handler");
        PathPattern pattern = PathPattern.compile(path);
        List<RouteOption> checkedOptions = validateOptions(options);
        synchronized (lifecycleLock) {
            requireNew("route registration");
            synchronized (routeLock) {
                boolean duplicate = routes.stream().anyMatch(route ->
                        route.method() == method && route.pattern().shape().equals(pattern.shape()));
                if (duplicate) {
                    throw new IllegalArgumentException("duplicate " + method + " route: " + path);
                }
                var updated = new ArrayList<>(routes);
                updated.add(new Route(method, pattern, handler, checkedOptions, nextRouteIndex++));
                routes = List.copyOf(updated);
            }
        }
        return this;
    }

    /**
     * Serves the files below {@code directory} under the URL {@code prefix}, for
     * {@code GET} and {@code HEAD}. {@code staticFiles("/assets", Path.of("public"))}
     * answers {@code /assets/app.js} with {@code public/app.js}, and {@code /assets/}
     * with {@code public/index.html}. There are no directory listings.
     *
     * <p>Files are streamed with a {@code Content-Type} from their extension,
     * {@code X-Content-Type-Options: nosniff}, and {@code Last-Modified}; a matching
     * {@code If-Modified-Since} answers {@code 304}. Dotfiles such as {@code .env},
     * {@code ..} segments, and symbolic links that lead outside the directory answer
     * {@code 404}, the same as a missing file.
     *
     * <p>The files form an ordinary route: middleware, CORS, and default route options
     * such as {@link #apiKey(Predicate)} apply. Pass {@link Auth#none()} to serve them
     * without authentication. More specific routes under the same prefix take precedence.
     *
     * @param prefix    the URL prefix, such as {@code /assets}, or {@code /} for the root
     * @param directory an existing directory; it is resolved to its real path now
     * @param options   route options, as for {@link #get(String, Handler, RouteOption...)}
     * @throws IllegalArgumentException if the prefix is invalid or the directory does not exist
     */
    public Volt staticFiles(String prefix, Path directory, RouteOption... options) {
        staticRoutePath(prefix);
        var handler = new StaticFiles(directory);
        return get(staticRoutePath(prefix), handler, options);
    }

    /**
     * Serves the class path resources below {@code root} under the URL {@code prefix},
     * for {@code GET} and {@code HEAD}, using the current thread's context class loader.
     * Use it to ship a web UI inside the application jar:
     * {@code staticResources("/", "public", Auth.none())} answers {@code /app.js} with
     * the resource {@code public/app.js}, from a class path directory such as
     * {@code target/classes} or from inside a jar.
     *
     * <p>Behaves like {@link #staticFiles(String, Path, RouteOption...)}: the same
     * headers, {@code 304} handling, {@code index.html} for directories, no listings,
     * and {@code 404} for dot segments, dotfiles, and symbolic links that lead outside
     * the root. {@code Last-Modified} is sent when the class path entry records a time.
     *
     * @param prefix  the URL prefix, such as {@code /assets}, or {@code /} for the root
     * @param root    a resource directory such as {@code public} or {@code /static/web};
     *                the class path root itself is refused, because it holds classes and
     *                configuration
     * @param options route options, as for {@link #get(String, Handler, RouteOption...)}
     * @throws IllegalArgumentException if the prefix or root is invalid, or the root is not
     *                                  on the class path
     * @see #staticResources(String, String, ClassLoader, RouteOption...)
     */
    public Volt staticResources(String prefix, String root, RouteOption... options) {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        return staticResources(prefix, root, loader != null ? loader : Volt.class.getClassLoader(), options);
    }

    /**
     * Serves the resources below {@code root} that {@code loader} finds, under the URL
     * {@code prefix}. Resources from directories and jar files are served; other URL
     * schemes answer {@code 404}. See
     * {@link #staticResources(String, String, RouteOption...)}.
     *
     * @param prefix  the URL prefix, such as {@code /assets}, or {@code /} for the root
     * @param root    a resource directory such as {@code public}; not the class path root
     * @param loader  the class loader to look resources up with
     * @param options route options, as for {@link #get(String, Handler, RouteOption...)}
     * @throws IllegalArgumentException if the prefix or root is invalid, or the root is not
     *                                  found by {@code loader}
     */
    public Volt staticResources(String prefix, String root, ClassLoader loader, RouteOption... options) {
        String path = staticRoutePath(prefix);
        var handler = new StaticResources(root, Objects.requireNonNull(loader, "loader"));
        return get(path, handler, options);
    }

    private static String staticRoutePath(String prefix) {
        PathPattern pattern = PathPattern.compile(prefix);
        if (pattern.wildcard() || prefix.indexOf('{') >= 0 || prefix.indexOf('}') >= 0) {
            throw new IllegalArgumentException("static files prefix must not contain a wildcard or parameter");
        }
        if (prefix.length() > 1 && prefix.endsWith("/")) {
            throw new IllegalArgumentException("static files prefix must not end with '/'");
        }
        return prefix.equals("/") ? "/*" : prefix + "/*";
    }

    public Volt path(String prefix, Consumer<RouteGroup> routes) {
        Objects.requireNonNull(routes, "routes");
        PathPattern pattern = PathPattern.compile(prefix);
        if (pattern.wildcard()) {
            throw new IllegalArgumentException("route group prefix must not contain a wildcard");
        }
        if (prefix.length() > 1 && prefix.endsWith("/")) {
            throw new IllegalArgumentException("route group prefix must not end with '/'");
        }
        synchronized (lifecycleLock) {
            requireNew("route group registration");
            routes.accept(new RouteGroup(this, prefix));
        }
        return this;
    }

    public Volt before(Handler handler) {
        return before("/*", handler);
    }

    public Volt before(String path, Handler handler) {
        addFilter(true, path, handler);
        return this;
    }

    public Volt after(Handler handler) {
        return after("/*", handler);
    }

    public Volt after(String path, Handler handler) {
        addFilter(false, path, handler);
        return this;
    }

    public <T extends Throwable> Volt exception(Class<T> type, ExceptionMapper<T> mapper) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(mapper, "mapper");
        synchronized (lifecycleLock) {
            requireNew("exception mappers");
            synchronized (exceptionLock) {
                var updated = new ArrayList<>(exceptionMappers);
                updated.removeIf(existing -> existing.type() == type);
                updated.add(new MapperRegistration<>(type, mapper));
                exceptionMappers = List.copyOf(updated);
            }
        }
        return this;
    }

    public Volt start() {
        synchronized (lifecycleLock) {
            if (state == State.STARTED) {
                throw new IllegalStateException("server is already running");
            }
            if (state != State.NEW) {
                throw new IllegalStateException("a server that has already been used cannot be started");
            }

            List<Route> resolvedRoutes = resolveRouteHandlers();
            ExecutorService newExecutor = Executors.newThreadPerTaskExecutor(
                    Thread.ofVirtual().name("volt-request-", 0).factory());
            HttpServer newTransport = null;
            try {
                newTransport = HttpServer.create(new InetSocketAddress(configuredPort), 0);
                newTransport.createContext("/", this::handleExchange);
                newTransport.setExecutor(newExecutor);
                activeRoutes = resolvedRoutes;
                newTransport.start();
            } catch (IOException exception) {
                activeRoutes = List.of();
                newExecutor.shutdownNow();
                throw new UncheckedIOException("failed to bind Volt server to port " + configuredPort, exception);
            } catch (RuntimeException exception) {
                activeRoutes = List.of();
                if (newTransport != null) {
                    newTransport.stop(0);
                }
                newExecutor.shutdownNow();
                throw exception;
            }

            transport = newTransport;
            executor = newExecutor;
            state = State.STARTED;
            if (installShutdownHook) {
                shutdownHook = new Thread(() -> stop(DEFAULT_SHUTDOWN_GRACE), "volt-shutdown");
                try {
                    Runtime.getRuntime().addShutdownHook(shutdownHook);
                } catch (RuntimeException exception) {
                    newTransport.stop(0);
                    newExecutor.shutdownNow();
                    transport = null;
                    executor = null;
                    shutdownHook = null;
                    activeRoutes = List.of();
                    state = State.NEW;
                    throw exception;
                }
            }
            return this;
        }
    }

    public boolean isRunning() {
        return state == State.STARTED;
    }

    public int localPort() {
        if (state != State.STARTED) {
            throw new IllegalStateException("server is not running");
        }
        HttpServer current = transport;
        if (current == null) {
            throw new IllegalStateException("server is not running");
        }
        return current.getAddress().getPort();
    }

    public InetSocketAddress localAddress() {
        if (state != State.STARTED) {
            throw new IllegalStateException("server is not running");
        }
        HttpServer current = transport;
        if (current == null) {
            throw new IllegalStateException("server is not running");
        }
        return current.getAddress();
    }

    public Volt stop(Duration gracePeriod) {
        Objects.requireNonNull(gracePeriod, "gracePeriod");
        if (gracePeriod.isNegative()) {
            throw new IllegalArgumentException("grace period must not be negative");
        }
        synchronized (lifecycleLock) {
            if (state == State.STOPPED) {
                return this;
            }
            if (state == State.NEW) {
                state = State.STOPPED;
                return this;
            }
            int seconds = delaySeconds(gracePeriod);
            long deadline = deadline(gracePeriod);
            HttpServer currentTransport = transport;
            ExecutorService currentExecutor = executor;
            state = State.STOPPING;
            try {
                if (currentTransport != null) {
                    currentTransport.stop(seconds);
                }
                boolean drained = awaitInFlight(deadline);
                if (currentExecutor != null) {
                    currentExecutor.shutdown();
                    if (!drained || !awaitTermination(currentExecutor, deadline)) {
                        currentExecutor.shutdownNow();
                    }
                }
            } finally {
                Thread hook = shutdownHook;
                shutdownHook = null;
                transport = null;
                executor = null;
                activeRoutes = List.of();
                state = State.STOPPED;
                if (hook != null && hook != Thread.currentThread()) {
                    try {
                        Runtime.getRuntime().removeShutdownHook(hook);
                    } catch (IllegalStateException ignored) {
                        LOGGER.log(System.Logger.Level.DEBUG, "JVM shutdown is already in progress");
                    }
                }
            }
            return this;
        }
    }

    public Volt stop() {
        return stop(Duration.ZERO);
    }

    @Override
    public void close() {
        stop(DEFAULT_SHUTDOWN_GRACE);
    }

    private void handleExchange(HttpExchange exchange) {
        requestStarted();
        processExchange(exchange);
    }

    void dispatchForTest(HttpExchange exchange) {
        Objects.requireNonNull(exchange, "exchange");
        synchronized (lifecycleLock) {
            if (state == State.NEW) {
                activeRoutes = resolveRouteHandlers();
                state = State.TESTING;
            } else if (state == State.STOPPING || state == State.STOPPED) {
                throw new IllegalStateException("server is stopped");
            }
            requestStarted();
        }
        processExchange(exchange);
    }

    private void processExchange(HttpExchange exchange) {
        long startedNanos = System.nanoTime();
        try {
            Context context = new Context(exchange, maxBodySize, jsonCodec);
            context.securityHeaders(securityHeaders);
            String idHeader = requestIdHeader;
            if (idHeader != null) {
                context.requestId(idHeader, RequestIds.resolve(exchange.getRequestHeaders().get(idHeader)));
            }
            PathPattern.RequestPath requestPath = null;
            try {
                validateHeaders(exchange);
                requestPath = PathPattern.RequestPath.parse(context.uri().getRawPath());
                if (trailingSlash == TrailingSlash.IGNORE) {
                    PathPattern.RequestPath canonical = withoutTrailingSlash(requestPath);
                    if (canonical != null) {
                        requestPath = canonical;
                    }
                }
                dispatch(context, requestPath);
            } catch (VirtualMachineError | LinkageError fatal) {
                exchange.close();
                throw fatal;
            } catch (Throwable failure) {
                try {
                    handleFailure(failure, context);
                } catch (VirtualMachineError | LinkageError fatal) {
                    exchange.close();
                    throw fatal;
                }
            }
            if (requestPath != null) {
                try {
                    runFilters(afterFilters, requestPath, context, false);
                } catch (VirtualMachineError | LinkageError fatal) {
                    exchange.close();
                    throw fatal;
                } catch (Throwable failure) {
                    try {
                        handleFailure(failure, context);
                    } catch (VirtualMachineError | LinkageError fatal) {
                        exchange.close();
                        throw fatal;
                    }
                }
            }
            Context.StreamAborted aborted = null;
            try {
                if (etags) {
                    context.applyEtag();
                }
                int minimumBytes = compressionMinimumBytes;
                if (minimumBytes >= 0) {
                    context.applyCompression(minimumBytes);
                }
                context.commit();
            } catch (Context.StreamAborted exception) {
                // The exchange stays open on purpose: throwing it out of the handler makes the
                // server drop the connection, so the body is never ended with its last chunk.
                aborted = exception;
                LOGGER.log(
                        exception.clientGone() ? System.Logger.Level.DEBUG : System.Logger.Level.WARNING,
                        "streamed response was aborted",
                        exception.getCause());
            } catch (IOException exception) {
                exchange.close();
                LOGGER.log(System.Logger.Level.WARNING, "failed to write HTTP response", exception);
            } catch (RuntimeException exception) {
                exchange.close();
                LOGGER.log(System.Logger.Level.ERROR, "invalid HTTP response", exception);
            }
            logRequest(context, startedNanos);
            if (aborted != null) {
                throw aborted;
            }
        } finally {
            requestFinished();
        }
    }

    private void logRequest(Context context, long startedNanos) {
        Consumer<? super RequestLog> sink = requestLogSink;
        if (sink == null) {
            return;
        }
        try {
            String path = context.uri().getRawPath();
            var entry = new RequestLog(
                    context.method(),
                    path == null ? "" : path,
                    context.status(),
                    Duration.ofNanos(System.nanoTime() - startedNanos));
            String requestId = context.requestId();
            if (sink == SYSTEM_REQUEST_LOG && requestId != null) {
                REQUEST_LOGGER.log(System.Logger.Level.INFO, entry + " id=" + requestId);
            } else {
                sink.accept(entry);
            }
        } catch (VirtualMachineError | LinkageError fatal) {
            throw fatal;
        } catch (Throwable failure) {
            LOGGER.log(System.Logger.Level.WARNING, "request log sink failed", failure);
        }
    }

    private void dispatch(Context context, PathPattern.RequestPath requestPath) throws Exception {
        runFilters(beforeFilters, requestPath, context, true);
        if (context.responded()) {
            return;
        }
        if (trailingSlash == TrailingSlash.REDIRECT) {
            PathPattern.RequestPath canonical = withoutTrailingSlash(requestPath);
            if (canonical != null) {
                String query = context.uri().getRawQuery();
                context.redirect(query == null ? canonical.value() : canonical.value() + "?" + query, 308);
                return;
            }
        }

        var candidates = new ArrayList<RouteCandidate>();
        for (Route route : activeRoutes) {
            PathPattern.Match match = route.pattern().match(requestPath);
            if (match != null) {
                candidates.add(new RouteCandidate(route, match));
            }
        }
        if (candidates.isEmpty()) {
            throw new NotFound(null);
        }

        String requestMethod = context.method();
        RouteCandidate selected = candidates.stream()
                .filter(candidate -> candidate.route().method().name().equals(requestMethod))
                .max(ROUTE_SPECIFICITY)
                .orElse(null);
        if (selected == null && requestMethod.equals("HEAD")) {
            selected = candidates.stream()
                    .filter(candidate -> candidate.route().method() == HttpMethod.GET)
                    .max(ROUTE_SPECIFICITY)
                    .orElse(null);
        }
        if (selected == null) {
            throw new MethodNotAllowed(allowedMethods(candidates));
        }

        context.pathParameters(selected.match().parameters());
        selected.route().handler().handle(context);
    }

    /**
     * The path without its trailing slash, if no route matches {@code path} as is (a
     * parameter bound to the empty final segment does not count) and some route matches
     * the shorter path; otherwise {@code null}.
     */
    private PathPattern.RequestPath withoutTrailingSlash(PathPattern.RequestPath path) {
        PathPattern.RequestPath canonical = path.withoutTrailingSlash();
        if (canonical == null) {
            return null;
        }
        boolean canonicalMatches = false;
        for (Route route : activeRoutes) {
            PathPattern pattern = route.pattern();
            if (pattern.match(path) != null && !pattern.bindsEmptyFinalParameter(path)) {
                return null;
            }
            canonicalMatches |= pattern.match(canonical) != null;
        }
        return canonicalMatches ? canonical : null;
    }

    private void runFilters(
            List<Filter> filters,
            PathPattern.RequestPath path,
            Context context,
            boolean stopOnResponse) throws Exception {
        for (Filter filter : filters) {
            if (filter.pattern().match(path) != null) {
                filter.handler().handle(context);
                if (stopOnResponse && context.responded()) {
                    break;
                }
            }
        }
    }

    private Handler effectiveHandler(Route route) {
        var effective = new LinkedHashMap<String, RouteOption>();
        for (RouteOption option : defaultRouteOptions) {
            effective.put(option.key(), option);
        }
        for (RouteOption option : route.options()) {
            effective.put(option.key(), option);
        }
        var ordered = new ArrayList<>(effective.values());
        ordered.sort(Comparator.comparingInt(RouteOption::order));
        Handler handler = route.handler();
        for (int index = ordered.size() - 1; index >= 0; index--) {
            handler = Objects.requireNonNull(ordered.get(index).wrap(handler), "wrapped route handler");
        }
        return handler;
    }

    private List<Route> resolveRouteHandlers() {
        var resolved = new ArrayList<Route>(routes.size());
        for (Route route : routes) {
            resolved.add(new Route(
                    route.method(),
                    route.pattern(),
                    effectiveHandler(route),
                    List.of(),
                    route.index()));
        }
        return List.copyOf(resolved);
    }

    private List<String> allowedMethods(List<RouteCandidate> candidates) {
        EnumSet<HttpMethod> methods = EnumSet.noneOf(HttpMethod.class);
        candidates.forEach(candidate -> methods.add(candidate.route().method()));
        if (methods.contains(HttpMethod.GET)) {
            methods.add(HttpMethod.HEAD);
        }
        return methods.stream().map(Enum::name).toList();
    }

    private void handleFailure(Throwable failure, Context context) {
        MapperRegistration<?> registration = findMapper(failure);
        if (failure instanceof HttpException
                && registration != null
                && !HttpException.class.isAssignableFrom(registration.type())) {
            registration = null;
        }
        try {
            context.resetResponse();
            if (registration != null) {
                registration.handle(failure, context);
            } else if (failure instanceof HttpException httpException) {
                context.status(httpException.status());
                httpException.headers().forEach(context::header);
                context.errorJson(httpException.getMessage());
            } else {
                LOGGER.log(System.Logger.Level.ERROR, "uncaught request failure", failure);
                context.status(500);
                context.errorJson("internal server error");
            }
        } catch (VirtualMachineError | LinkageError fatal) {
            throw fatal;
        } catch (Throwable mapperFailure) {
            LOGGER.log(System.Logger.Level.ERROR, "exception mapper failed", mapperFailure);
            LOGGER.log(System.Logger.Level.ERROR, "original request failure", failure);
            context.resetResponse();
            context.status(500);
            context.errorJson("internal server error");
        }
        for (Cors cors : corsPolicies) {
            try {
                cors.applyErrorHeaders(context);
            } catch (VirtualMachineError | LinkageError fatal) {
                throw fatal;
            } catch (Throwable corsFailure) {
                LOGGER.log(System.Logger.Level.WARNING, "failed to apply CORS error headers", corsFailure);
            }
        }
    }

    private MapperRegistration<?> findMapper(Throwable failure) {
        MapperRegistration<?> best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (MapperRegistration<?> candidate : exceptionMappers) {
            if (candidate.type().isInstance(failure)) {
                int distance = typeDistance(failure.getClass(), candidate.type());
                if (distance < bestDistance) {
                    best = candidate;
                    bestDistance = distance;
                }
            }
        }
        return best;
    }

    private int typeDistance(Class<?> actual, Class<?> target) {
        if (actual == target) {
            return 0;
        }
        var queue = new ArrayDeque<Class<?>>();
        var distances = new ArrayDeque<Integer>();
        var visited = new HashSet<Class<?>>();
        queue.add(actual);
        distances.add(0);
        visited.add(actual);
        while (!queue.isEmpty()) {
            Class<?> current = queue.remove();
            int distance = distances.remove();
            Class<?> parent = current.getSuperclass();
            if (parent != null && visited.add(parent)) {
                if (parent == target) {
                    return distance + 1;
                }
                queue.add(parent);
                distances.add(distance + 1);
            }
            for (Class<?> contract : current.getInterfaces()) {
                if (visited.add(contract)) {
                    if (contract == target) {
                        return distance + 1;
                    }
                    queue.add(contract);
                    distances.add(distance + 1);
                }
            }
        }
        return Integer.MAX_VALUE - 1;
    }

    private void validateHeaders(HttpExchange exchange) {
        int count = 0;
        long bytes = 0;
        for (var entry : exchange.getRequestHeaders().entrySet()) {
            for (String value : entry.getValue()) {
                count++;
                bytes += entry.getKey().getBytes(StandardCharsets.ISO_8859_1).length;
                bytes += value.getBytes(StandardCharsets.ISO_8859_1).length;
                if (count > maxHeaderCount || bytes > maxHeaderBytes) {
                    throw new RequestHeaderFieldsTooLarge("request headers exceed configured limits");
                }
            }
        }
    }

    private void addFilter(boolean before, String path, Handler handler) {
        Filter filter = new Filter(PathPattern.compile(path), Objects.requireNonNull(handler, "handler"));
        synchronized (lifecycleLock) {
            requireNew(before ? "before filters" : "after filters");
            synchronized (filterLock) {
                if (before) {
                    var updated = new ArrayList<>(beforeFilters);
                    updated.add(filter);
                    beforeFilters = List.copyOf(updated);
                } else {
                    var updated = new ArrayList<>(afterFilters);
                    updated.add(filter);
                    afterFilters = List.copyOf(updated);
                }
            }
        }
    }

    private List<RouteOption> validateOptions(RouteOption[] options) {
        if (options == null) {
            throw new IllegalArgumentException("route options must not be null");
        }
        var checked = new ArrayList<RouteOption>(options.length);
        var keys = new java.util.HashSet<String>();
        for (RouteOption option : options) {
            RouteOption value = validateOption(option);
            if (!keys.add(value.key())) {
                throw new IllegalArgumentException("duplicate route option key: " + value.key());
            }
            checked.add(value);
        }
        return List.copyOf(checked);
    }

    private RouteOption validateOption(RouteOption option) {
        Objects.requireNonNull(option, "route option");
        String key = Objects.requireNonNull(option.key(), "route option key");
        if (key.isBlank()) {
            throw new IllegalArgumentException("route option key must not be blank");
        }
        return option;
    }

    private void requireNew(String subject) {
        if (state != State.NEW) {
            throw new IllegalStateException(subject + " cannot be changed after the server starts");
        }
    }

    private int delaySeconds(Duration duration) {
        if (duration.isZero()) {
            return 0;
        }
        long seconds = duration.getSeconds();
        if (seconds > Integer.MAX_VALUE
                || seconds == Integer.MAX_VALUE && duration.getNano() > 0) {
            throw new IllegalArgumentException("grace period is too large");
        }
        return (int) seconds;
    }

    JsonCodec jsonCodecForTest() {
        return jsonCodec;
    }

    private void requestStarted() {
        synchronized (inFlightLock) {
            inFlightRequests++;
        }
    }

    private void requestFinished() {
        synchronized (inFlightLock) {
            inFlightRequests--;
            if (inFlightRequests == 0) {
                inFlightLock.notifyAll();
            }
        }
    }

    private boolean awaitInFlight(long deadline) {
        synchronized (inFlightLock) {
            while (inFlightRequests > 0) {
                long remaining = remainingNanos(deadline);
                if (remaining <= 0) {
                    return false;
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(inFlightLock, remaining);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return true;
        }
    }

    private boolean awaitTermination(ExecutorService currentExecutor, long deadline) {
        long remaining = remainingNanos(deadline);
        if (remaining <= 0) {
            return currentExecutor.isTerminated();
        }
        try {
            return currentExecutor.awaitTermination(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private long deadline(Duration duration) {
        long nanos;
        try {
            nanos = duration.toNanos();
        } catch (ArithmeticException exception) {
            return Long.MAX_VALUE;
        }
        long now = System.nanoTime();
        long result = now + nanos;
        return result < 0 && now > 0 ? Long.MAX_VALUE : result;
    }

    private long remainingNanos(long deadline) {
        return deadline == Long.MAX_VALUE ? Long.MAX_VALUE : deadline - System.nanoTime();
    }

    private enum State {
        NEW,
        STARTED,
        TESTING,
        STOPPING,
        STOPPED
    }

    private record Route(
            HttpMethod method,
            PathPattern pattern,
            Handler handler,
            List<RouteOption> options,
            long index) {
    }

    private record RouteCandidate(Route route, PathPattern.Match match) {
    }

    private record Filter(PathPattern pattern, Handler handler) {
    }

    private record MapperRegistration<T extends Throwable>(Class<T> type, ExceptionMapper<T> mapper) {
        void handle(Throwable failure, Context context) throws Exception {
            mapper.handle(type.cast(failure), context);
        }
    }
}
