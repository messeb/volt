package net.messeb.volt;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.GZIPOutputStream;

public final class Context {
    private static final byte[] EMPTY = new byte[0];
    private static final int FILE_BUFFER_SIZE = 64 * 1024;

    private final HttpExchange exchange;
    private final long maxBodySize;
    private final JsonCodec jsonCodec;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    private final Headers responseHeaders = new Headers();
    private volatile Map<String, String> pathParameters = Map.of();
    private volatile Map<String, List<String>> queryParameters;
    private volatile FutureTask<Map<String, List<String>>> formParametersTask;
    private volatile FutureTask<byte[]> requestBodyTask;
    private volatile Map<String, String> requestCookies;
    private int status = 200;
    private byte[] responseBody;
    private Path responseFile;
    private URL responseResource;
    private StreamWriter responseStream;
    private InputStream responseInput;
    private boolean responseSelected;
    private boolean committed;
    private int streamCompressionMinimum = -1;
    private String requestIdHeader;
    private String requestId;
    private List<Map.Entry<String, String>> securityHeaders = List.of();

    Context(HttpExchange exchange, long maxBodySize, JsonCodec jsonCodec) {
        this.exchange = Objects.requireNonNull(exchange, "exchange");
        this.maxBodySize = maxBodySize;
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
    }

    public String method() {
        return exchange.getRequestMethod();
    }

    public URI uri() {
        return exchange.getRequestURI();
    }

    public String requestPath() {
        return uri().getPath();
    }

    public InetSocketAddress remoteAddress() {
        return exchange.getRemoteAddress();
    }

    public InetSocketAddress localAddress() {
        return exchange.getLocalAddress();
    }

    public String path(String name) {
        requireName(name, "path parameter");
        return pathParameters.get(name);
    }

    public String pathRequired(String name) {
        String value = path(name);
        if (value == null) {
            throw new BadRequest("missing path parameter: " + name);
        }
        return value;
    }

    /**
     * Returns a path parameter as an {@code int}.
     *
     * <p>The value must be an optional {@code +} or {@code -} followed by ASCII
     * digits {@code 0-9} and fit in an {@code int}. Non-ASCII digits are refused
     * so that each number has one spelling.
     *
     * @param name the parameter name from the route pattern
     * @return the parsed value
     * @throws BadRequest if the parameter is missing, malformed, or out of range
     */
    public int pathInt(String name) {
        return (int) parseInteger(pathRequired(name), Integer.MIN_VALUE, Integer.MAX_VALUE,
                "invalid integer path parameter: " + name);
    }

    /**
     * Returns a path parameter as a {@code long}, with the same rules as
     * {@link #pathInt(String)}.
     *
     * @param name the parameter name from the route pattern
     * @return the parsed value
     * @throws BadRequest if the parameter is missing, malformed, or out of range
     */
    public long pathLong(String name) {
        return parseInteger(pathRequired(name), Long.MIN_VALUE, Long.MAX_VALUE,
                "invalid integer path parameter: " + name);
    }

    public String query(String name) {
        List<String> values = queryValues(name);
        return values.isEmpty() ? null : values.getFirst();
    }

    public String query(String name, String fallback) {
        String value = query(name);
        return value == null ? fallback : value;
    }

    public String queryRequired(String name) {
        String value = query(name);
        if (value == null) {
            throw new BadRequest("missing query parameter: " + name);
        }
        return value;
    }

    public List<String> queryAll(String name) {
        return queryValues(name);
    }

    /**
     * Returns a query parameter as an {@code int}, or {@code fallback} when it is
     * absent. The value must be an optional sign followed by ASCII digits and fit
     * in an {@code int}.
     *
     * @param name the parameter name
     * @param fallback the value to return when the parameter is absent
     * @return the parsed value or {@code fallback}
     * @throws BadRequest if the value is malformed or out of range
     */
    public int queryInt(String name, int fallback) {
        String value = query(name);
        if (value == null) {
            return fallback;
        }
        return (int) parseInteger(value, Integer.MIN_VALUE, Integer.MAX_VALUE,
                "invalid integer query parameter: " + name);
    }

    /**
     * Returns a query parameter as a {@code long}, or {@code fallback} when it is
     * absent, with the same rules as {@link #queryInt(String, int)}.
     *
     * @param name the parameter name
     * @param fallback the value to return when the parameter is absent
     * @return the parsed value or {@code fallback}
     * @throws BadRequest if the value is malformed or out of range
     */
    public long queryLong(String name, long fallback) {
        String value = query(name);
        if (value == null) {
            return fallback;
        }
        return parseInteger(value, Long.MIN_VALUE, Long.MAX_VALUE,
                "invalid integer query parameter: " + name);
    }

    public boolean queryBool(String name, boolean fallback) {
        String value = query(name);
        if (value == null) {
            return fallback;
        }
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "on" -> true;
            case "false", "0", "no", "off" -> false;
            default -> throw new BadRequest("invalid boolean query parameter: " + name);
        };
    }

    public String header(String name) {
        validateHeaderName(name);
        return exchange.getRequestHeaders().getFirst(name);
    }

    public List<String> headerAll(String name) {
        validateHeaderName(name);
        List<String> values = exchange.getRequestHeaders().get(name);
        return values == null ? List.of() : List.copyOf(values);
    }

    public String headerRequired(String name) {
        String value = header(name);
        if (value == null) {
            throw new BadRequest("missing request header: " + name);
        }
        return value;
    }

    public Map<String, List<String>> headers() {
        var copy = new LinkedHashMap<String, List<String>>();
        exchange.getRequestHeaders().forEach((name, values) -> copy.put(name, List.copyOf(values)));
        return Collections.unmodifiableMap(copy);
    }

    public String contentType() {
        return header("Content-Type");
    }

    public String userAgent() {
        return header("User-Agent");
    }

    /**
     * Picks the response media type the client prefers from {@code types}, the way
     * Express's {@code req.accepts} does. The {@code Accept} request field is read per
     * RFC 9110 section 12.5.1: {@code type/subtype}, {@code type/*}, and {@code *}{@code /*}
     * ranges with {@code q} weights, where {@code q=0} refuses and the most specific
     * matching range sets an offer's weight. Offers rank by weight, then by how specific
     * their range is, then by the range's position in {@code Accept}, then by the order
     * of {@code types}. Without an {@code Accept} field the first type is returned.
     * Invalid list members are skipped, and a range with media type parameters (such as
     * {@code text/html;level=1}) does not match a type offered without them.
     *
     * <p>Adds {@code Vary: Accept} to the response, because it now depends on that
     * header. Error responses start with fresh headers, so throw {@link NotAcceptable},
     * which carries {@code Vary: Accept}, when nothing is acceptable.
     *
     * <pre>{@code
     * String type = ctx.accepts("application/json", "text/html");
     * if (type == null) throw new NotAcceptable();
     * }</pre>
     *
     * @param types concrete {@code type/subtype} media types, without wildcards or parameters
     * @return the preferred element of {@code types}, exactly as passed, or {@code null}
     *         if the client accepts none of them
     * @throws NullPointerException if {@code types} or one of its elements is {@code null}
     * @throws IllegalArgumentException if {@code types} is empty or an element is not a
     *         concrete media type
     */
    public String accepts(String... types) {
        Objects.requireNonNull(types, "types");
        if (types.length == 0) {
            throw new IllegalArgumentException("at least one media type is required");
        }
        var offers = new ArrayList<String[]>(types.length);
        for (String type : types) {
            Objects.requireNonNull(type, "media type");
            String[] parsed = ContentNegotiation.concreteType(type);
            if (parsed == null) {
                throw new IllegalArgumentException(
                        "media type must be a concrete type/subtype without parameters: " + type);
            }
            offers.add(parsed);
        }
        if (!committed && !ContentNegotiation.varyCovers(responseHeaders.get("Vary"), "Accept")) {
            responseHeaders.add("Vary", "Accept");
        }
        int preferred = ContentNegotiation.preferred(exchange.getRequestHeaders().get("Accept"), offers);
        return preferred < 0 ? null : types[preferred];
    }

    public String bearerToken() {
        String authorization = header("Authorization");
        if (authorization == null || authorization.length() < 8
                || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = authorization.substring(7).trim();
        if (token.isEmpty() || token.chars().anyMatch(Character::isWhitespace)) {
            return null;
        }
        return token;
    }

    /**
     * Returns the value of the named request cookie, or {@code null} when the request
     * does not carry it. When a name appears more than once, the first value wins.
     * Values are returned as sent, without URL decoding; surrounding double quotes are
     * removed.
     *
     * @throws IllegalArgumentException if the name is not a valid cookie name
     */
    public String cookie(String name) {
        Cookie.validateName(name);
        return cookies().get(name);
    }

    /**
     * Returns every request cookie as an unmodifiable map in the order sent. Pairs that
     * are not {@code name=value} with a token name and cookie-octet value are skipped,
     * so a malformed {@code Cookie} header never fails the request.
     */
    public Map<String, String> cookies() {
        Map<String, String> parsed = requestCookies;
        if (parsed == null) {
            parsed = parseCookies(exchange.getRequestHeaders().get("Cookie"));
            requestCookies = parsed;
        }
        return parsed;
    }

    /**
     * Adds a {@code Set-Cookie} header with the secure defaults of
     * {@link Cookie#of(String, String)}: {@code Path=/}, {@code HttpOnly}, and
     * {@code SameSite=Lax}.
     *
     * @throws IllegalArgumentException if the name or value is invalid
     * @throws IllegalStateException if the response is already committed
     */
    public Context cookie(String name, String value) {
        return cookie(Cookie.of(name, value));
    }

    /**
     * Adds a {@code Set-Cookie} header for the given cookie.
     *
     * @throws IllegalStateException if the response is already committed, or the cookie
     *     breaks the {@code SameSite=None} or name prefix rules
     */
    public Context cookie(Cookie cookie) {
        Objects.requireNonNull(cookie, "cookie");
        ensureMutable();
        responseHeaders.add("Set-Cookie", cookie.toSetCookieHeader());
        return this;
    }

    /**
     * Tells the browser to delete the named cookie set with {@code Path=/} and no
     * {@code Domain}. Use {@link #clearCookie(Cookie)} for a cookie set with another
     * path or domain, or with the {@code __Secure-} or {@code __Host-} prefix.
     */
    public Context clearCookie(String name) {
        return clearCookie(Cookie.of(name, ""));
    }

    /**
     * Tells the browser to delete the cookie with the same name, path, and domain as the
     * given one: the value is sent empty with {@code Max-Age=0}, and the other attributes
     * are kept so that prefixed cookies are accepted.
     */
    public Context clearCookie(Cookie cookie) {
        Objects.requireNonNull(cookie, "cookie");
        ensureMutable();
        responseHeaders.add("Set-Cookie", cookie.toClearHeader());
        return this;
    }

    static Map<String, String> parseCookies(List<String> headerValues) {
        if (headerValues == null || headerValues.isEmpty()) {
            return Map.of();
        }
        var cookies = new LinkedHashMap<String, String>();
        for (String headerValue : headerValues) {
            for (String pair : headerValue.split(";")) {
                int equals = pair.indexOf('=');
                if (equals < 0) {
                    continue;
                }
                String name = pair.substring(0, equals).trim();
                String value = pair.substring(equals + 1).trim();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                if (Cookie.isToken(name) && Cookie.isCookieOctets(value)) {
                    cookies.putIfAbsent(name, value);
                }
            }
        }
        return Collections.unmodifiableMap(cookies);
    }

    public byte[] bodyBytes() {
        FutureTask<byte[]> task = requestBodyTask;
        if (task == null) {
            synchronized (this) {
                task = requestBodyTask;
                if (task == null) {
                    task = new FutureTask<>(() -> {
                        long contentLength = contentLength();
                        try {
                            return BodyReader.read(
                                    exchange.getRequestBody(),
                                    contentLength,
                                    maxBodySize);
                        } catch (IOException exception) {
                            throw new IllegalStateException("failed to read request body", exception);
                        }
                    });
                    requestBodyTask = task;
                }
            }
        }
        task.run();
        return await(task, "request body read").clone();
    }

    public String bodyString() {
        return new String(bodyBytes(), StandardCharsets.UTF_8);
    }

    public <T> T body(Class<T> type) {
        Objects.requireNonNull(type, "type");
        try {
            return jsonCodec.decode(bodyBytes(), type);
        } catch (JsonException | IllegalArgumentException exception) {
            var badRequest = new BadRequest("malformed JSON request body");
            badRequest.initCause(exception);
            throw badRequest;
        }
    }

    public String formParam(String name) {
        requireName(name, "form parameter");
        List<String> values = formParameters().get(name);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    public List<String> formParams(String name) {
        requireName(name, "form parameter");
        List<String> values = formParameters().get(name);
        return values == null ? List.of() : values;
    }

    @SuppressWarnings("unchecked")
    public <T> T attribute(String name) {
        requireName(name, "attribute");
        return (T) attributes.get(name);
    }

    public Context attribute(String name, Object value) {
        requireName(name, "attribute");
        if (value == null) {
            attributes.remove(name);
        } else {
            attributes.put(name, value);
        }
        return this;
    }

    public int status() {
        return status;
    }

    public Context status(int status) {
        ensureMutable();
        if (status < 200 || status > 599) {
            throw new IllegalArgumentException("response status must be between 200 and 599");
        }
        if (bodyForbidden(status) && responseSelected && (responseBody.length > 0 || responseStream != null)) {
            throw new IllegalStateException("status " + status + " must not include a response body");
        }
        this.status = status;
        return this;
    }

    public Context header(String name, String value) {
        ensureMutable();
        validateHeader(name, value);
        responseHeaders.set(name, value);
        return this;
    }

    public Context addHeader(String name, String value) {
        ensureMutable();
        validateHeader(name, value);
        responseHeaders.add(name, value);
        return this;
    }

    public Context text(String value) {
        return response(Objects.requireNonNull(value, "value").getBytes(StandardCharsets.UTF_8),
                "text/plain; charset=utf-8");
    }

    public Context html(String value) {
        return response(Objects.requireNonNull(value, "value").getBytes(StandardCharsets.UTF_8),
                "text/html; charset=utf-8");
    }

    public Context json(Object value) {
        byte[] encoded = Objects.requireNonNull(jsonCodec.encode(value), "encoded JSON");
        return response(encoded.clone(), "application/json; charset=utf-8");
    }

    public Context bytes(byte[] value, String contentType) {
        Objects.requireNonNull(value, "value");
        validateHeader("Content-Type", contentType);
        return response(value.clone(), contentType);
    }

    public Context empty() {
        return response(EMPTY, null);
    }

    /**
     * Selects a streamed body: {@code writer} runs once, after filters and exception
     * mappers, when the status and headers are sent, and writes the body chunked. Call
     * {@code flush()} on the stream to push what was written so far to the client.
     *
     * <p>The writer does not run for {@code HEAD}. A streamed body has no
     * {@code Content-Length}, is not tagged by {@link Volt#etags()}, and is not compressed
     * by {@link Volt#compression()}. If the writer throws, or the client goes away, the
     * connection is closed without ending the body, so the client can tell the response was
     * cut off; nothing about the failure is written to the client. Closing the stream ends
     * the writer's output, not the response, and writes after the writer returns fail.
     *
     * @param writer writes the body
     * @param contentType the {@code Content-Type}, unless the response already has one
     * @throws IllegalStateException if a body is already selected, the response is
     *     committed, or the status does not allow a body
     */
    public Context stream(StreamWriter writer, String contentType) {
        Objects.requireNonNull(writer, "writer");
        validateHeader("Content-Type", contentType);
        if (bodyForbidden(status)) {
            throw new IllegalStateException("status " + status + " must not include a response body");
        }
        response(EMPTY, contentType);
        responseStream = writer;
        return this;
    }

    /**
     * Selects {@code input} as a streamed body, see {@link #stream(StreamWriter, String)}.
     * Volt always closes {@code input}: after it is sent, when the response is replaced
     * (for example by an exception mapper) or not sent, and when this method throws.
     *
     * @param input the body, read to its end
     * @param contentType the {@code Content-Type}, unless the response already has one
     */
    public Context stream(InputStream input, String contentType) {
        Objects.requireNonNull(input, "input");
        try {
            stream(output -> input.transferTo(output), contentType);
        } catch (RuntimeException failure) {
            closeQuietly(input);
            throw failure;
        }
        responseInput = input;
        return this;
    }

    /**
     * Sets {@code Content-Disposition: attachment}, so a browser downloads the response
     * body instead of displaying it. The content type is left as the response sets it.
     *
     * @throws IllegalStateException if the response is already committed
     */
    public Context attachment() {
        ensureMutable();
        responseHeaders.set("Content-Disposition", "attachment");
        return this;
    }

    /**
     * Sets {@code Content-Disposition: attachment} with a suggested file name, so a
     * browser downloads the response body under that name. Only the part after the last
     * {@code /} or {@code \} is used. A name of printable ASCII without {@code "},
     * {@code \}, or {@code %} is sent as {@code filename="..."}; any other name is sent
     * as an ASCII fallback, with {@code _} for each other character, plus a UTF-8
     * {@code filename*} (RFC 6266, RFC 8187). The content type is left as the response
     * sets it.
     *
     * @throws IllegalArgumentException if the name contains control characters,
     *     bidirectional controls (which can disguise an extension), or malformed
     *     UTF-16, is blank, {@code .} or {@code ..} after removing directories,
     *     or is longer than 255 UTF-8 bytes
     * @throws IllegalStateException if the response is already committed
     */
    public Context attachment(String filename) {
        String value = contentDisposition(Objects.requireNonNull(filename, "filename"));
        ensureMutable();
        responseHeaders.set("Content-Disposition", value);
        return this;
    }

    static String contentDisposition(String filename) {
        for (int index = 0; index < filename.length(); index++) {
            char character = filename.charAt(index);
            if (character < 0x20 || character >= 0x7f && character <= 0x9f) {
                throw new IllegalArgumentException("attachment filename contains a control character");
            }
            if (character == 0x061c || character == 0x200e || character == 0x200f
                    || character >= 0x202a && character <= 0x202e || character >= 0x2066 && character <= 0x2069) {
                throw new IllegalArgumentException("attachment filename contains a bidirectional control character");
            }
            if (Character.isHighSurrogate(character) && index + 1 < filename.length()
                    && Character.isLowSurrogate(filename.charAt(index + 1))) {
                index++;
            } else if (Character.isSurrogate(character)) {
                throw new IllegalArgumentException("attachment filename is not valid UTF-16");
            }
        }
        String name = filename.substring(Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\')) + 1);
        if (name.isBlank() || name.equals(".") || name.equals("..")) {
            throw new IllegalArgumentException("attachment filename must name a file");
        }
        byte[] utf8 = name.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > 255) {
            throw new IllegalArgumentException("attachment filename must not exceed 255 UTF-8 bytes");
        }
        var fallback = new StringBuilder(name.length());
        name.codePoints().forEach(codePoint -> fallback.append(
                codePoint >= 0x20 && codePoint < 0x7f && codePoint != '"' && codePoint != '\\' && codePoint != '%'
                        ? (char) codePoint : '_'));
        if (fallback.toString().equals(name)) {
            return "attachment; filename=\"" + name + "\"";
        }
        var encoded = new StringBuilder(utf8.length * 3);
        for (byte octet : utf8) {
            int unsigned = octet & 0xff;
            boolean attrChar = unsigned < 0x80 && (Character.isLetterOrDigit(unsigned)
                    || "!#$&+-.^_`|~".indexOf(unsigned) >= 0);
            if (attrChar) {
                encoded.append((char) unsigned);
            } else {
                encoded.append('%').append(Character.toUpperCase(Character.forDigit(unsigned >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(unsigned & 0xf, 16)));
            }
        }
        return "attachment; filename=\"" + fallback + "\"; filename*=UTF-8''" + encoded;
    }

    public Context redirect(String location) {
        return redirect(location, 302);
    }

    public Context redirect(String location, int status) {
        if (status < 300 || status > 399) {
            throw new IllegalArgumentException("redirect status must be between 300 and 399");
        }
        return status(status).header("Location", Objects.requireNonNull(location, "location")).empty();
    }

    public boolean responded() {
        return responseSelected;
    }

    /**
     * The ID of this request, or {@code null} when {@link Volt#requestIds()} is not
     * enabled. It is the caller's own ID when that was safe to accept, otherwise a
     * random UUID, and it is sent back in the response in the same header.
     */
    public String requestId() {
        return requestId;
    }

    void requestId(String headerName, String id) {
        requestIdHeader = Objects.requireNonNull(headerName, "headerName");
        requestId = Objects.requireNonNull(id, "id");
    }

    void pathParameters(Map<String, String> values) {
        pathParameters = Map.copyOf(values);
    }

    /** Selects a file as the response body; it is streamed when the response is written. */
    Context file(Path file, String contentType) {
        Objects.requireNonNull(file, "file");
        validateHeader("Content-Type", contentType);
        response(EMPTY, contentType);
        responseFile = file;
        return this;
    }

    /** Selects a class path resource as the response body; it is streamed when the response is written. */
    Context resource(URL resource, String contentType) {
        Objects.requireNonNull(resource, "resource");
        validateHeader("Content-Type", contentType);
        response(EMPTY, contentType);
        responseResource = resource;
        return this;
    }

    void resetResponse() {
        ensureMutable();
        status = 200;
        responseHeaders.clear();
        responseBody = null;
        responseFile = null;
        responseResource = null;
        closeQuietly(responseInput);
        responseStream = null;
        responseInput = null;
        responseSelected = false;
        streamCompressionMinimum = -1;
    }

    void errorJson(String message) {
        response(
                SimpleJsonCodec.INSTANCE.encode(Map.of("error", message)),
                "application/json; charset=utf-8");
    }

    void commit() throws IOException {
        if (committed) {
            throw new IllegalStateException("response is already committed");
        }
        byte[] body = responseSelected ? responseBody : EMPTY;
        boolean bodyForbidden = bodyForbidden(status);
        if (bodyForbidden && body.length != 0) {
            throw new IllegalStateException("status " + status + " must not include a response body");
        }

        boolean head = method().equalsIgnoreCase("HEAD");
        if (responseStream != null) {
            commitStream(head || bodyForbidden);
            return;
        }
        if (responseFile != null && !bodyForbidden) {
            commitFile(head);
            return;
        }
        if (responseResource != null && !bodyForbidden) {
            commitResource(head);
            return;
        }
        try {
            Headers target = exchange.getResponseHeaders();
            target.putAll(responseHeaders);
            applyDefaultHeaders(target);
            if (status == 204 || status == 304) {
                target.remove("Content-Length");
            } else {
                target.set("Content-Length", Integer.toString(body.length));
            }
            committed = true;
            exchange.sendResponseHeaders(
                    status,
                    bodyForbidden || head || body.length == 0 ? -1 : body.length);
            if (!head && !bodyForbidden && body.length > 0) {
                exchange.getResponseBody().write(body);
            }
        } finally {
            exchange.close();
        }
    }

    private void commitStream(boolean withoutBody) throws IOException {
        StreamWriter writer = responseStream;
        InputStream input = responseInput;
        responseInput = null;
        boolean aborted = false;
        try {
            Headers target = exchange.getResponseHeaders();
            target.putAll(responseHeaders);
            applyDefaultHeaders(target);
            target.remove("Content-Length");
            committed = true;
            exchange.sendResponseHeaders(status, withoutBody ? -1 : 0);
            if (!withoutBody) {
                StreamOutput output = new StreamOutput(exchange.getResponseBody());
                try {
                    writer.write(output);
                    output.close();
                } catch (Throwable failure) {
                    // Not closing the exchange leaves the body without its last chunk; the
                    // server then drops the connection, so the client sees a cut-off body.
                    aborted = true;
                    output.close();
                    if (failure instanceof VirtualMachineError || failure instanceof LinkageError) {
                        throw (Error) failure;
                    }
                    if (failure instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    throw new StreamAborted(output.clientGone(), failure);
                }
            }
        } finally {
            closeQuietly(input);
            if (!aborted) {
                exchange.close();
            }
        }
    }

    private void commitFile(boolean head) throws IOException {
        try (FileChannel channel = FileChannel.open(responseFile, StandardOpenOption.READ)) {
            // The length is taken from the open file, so it matches what is sent even if the file
            // is replaced meanwhile; a file that grows is cut at this length.
            long length = channel.size();
            Headers target = exchange.getResponseHeaders();
            target.putAll(responseHeaders);
            applyDefaultHeaders(target);
            boolean gzip = negotiateStreamCompression(target, length);
            if (!gzip) {
                target.set("Content-Length", Long.toString(length));
            }
            committed = true;
            exchange.sendResponseHeaders(status, head || length == 0 ? -1 : gzip ? 0 : length);
            if (!head && length > 0) {
                OutputStream output = gzip
                        ? new GZIPOutputStream(exchange.getResponseBody(), FILE_BUFFER_SIZE)
                        : exchange.getResponseBody();
                ByteBuffer buffer = ByteBuffer.allocate((int) Math.min(FILE_BUFFER_SIZE, length));
                long remaining = length;
                while (remaining > 0) {
                    buffer.clear().limit((int) Math.min(buffer.capacity(), remaining));
                    int read = channel.read(buffer);
                    if (read < 0) {
                        throw new IOException("file became shorter while it was being sent");
                    }
                    output.write(buffer.array(), 0, read);
                    remaining -= read;
                }
                if (output instanceof GZIPOutputStream compressed) {
                    compressed.finish();
                }
            }
        } finally {
            exchange.close();
        }
    }

    private void commitResource(boolean head) throws IOException {
        try {
            URLConnection connection = responseResource.openConnection();
            try (InputStream input = connection.getInputStream()) {
                // A jar entry normally knows its size; without one the body is sent chunked.
                long length = connection.getContentLengthLong();
                Headers target = exchange.getResponseHeaders();
                target.putAll(responseHeaders);
                applyDefaultHeaders(target);
                boolean gzip = negotiateStreamCompression(target, length);
                if (length >= 0 && !gzip) {
                    target.set("Content-Length", Long.toString(length));
                } else {
                    target.remove("Content-Length");
                }
                committed = true;
                exchange.sendResponseHeaders(
                        status, head || length == 0 ? -1 : gzip ? 0 : Math.max(length, 0));
                if (!head && length != 0) {
                    OutputStream output = gzip
                            ? new GZIPOutputStream(exchange.getResponseBody(), FILE_BUFFER_SIZE)
                            : exchange.getResponseBody();
                    byte[] buffer = new byte[FILE_BUFFER_SIZE];
                    long remaining = length < 0 ? Long.MAX_VALUE : length;
                    while (remaining > 0) {
                        int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                        if (read < 0) {
                            if (length >= 0) {
                                throw new IOException("resource became shorter while it was being sent");
                            }
                            break;
                        }
                        output.write(buffer, 0, read);
                        remaining -= read;
                    }
                    if (output instanceof GZIPOutputStream compressed) {
                        compressed.finish();
                    }
                }
            }
        } finally {
            exchange.close();
        }
    }

    /**
     * For {@link Volt#etags()}: tags a {@code 200} in-memory response to {@code GET} or
     * {@code HEAD} and turns it into {@code 304} when {@code If-None-Match} matches.
     */
    void applyEtag() {
        if (committed || !responseSelected || status != 200
                || responseFile != null || responseResource != null || responseStream != null) {
            return;
        }
        String requestMethod = method();
        if (!requestMethod.equals("GET") && !requestMethod.equals("HEAD")) {
            return;
        }
        List<String> existing = responseHeaders.get("ETag");
        String tag;
        if (existing == null || existing.isEmpty()) {
            tag = ETags.weak(responseBody);
            responseHeaders.set("ETag", tag);
        } else if (existing.size() == 1 && ETags.valid(existing.get(0))) {
            tag = existing.get(0);
        } else {
            return;
        }
        if (ETags.noneMatchHits(exchange.getRequestHeaders().get("If-None-Match"), tag)) {
            status = 304;
            responseBody = EMPTY;
            responseHeaders.remove("Content-Type");
        }
    }

    /**
     * For {@link Volt#compression(int)}: gzips an in-memory body of a compressible type
     * when the client accepts gzip, adding {@code Vary: Accept-Encoding} whenever the
     * response could have been compressed.
     */
    void applyCompression(int minimumBytes) {
        if (committed || !responseSelected || responseStream != null || bodyForbidden(status)
                || responseHeaders.containsKey("Content-Encoding")
                || !Compression.compressible(responseHeaders.getFirst("Content-Type"))
                || Compression.noTransform(responseHeaders.get("Cache-Control"))) {
            return;
        }
        if (responseFile != null || responseResource != null) {
            // The length of a streamed body is known only when it is opened, in commit().
            streamCompressionMinimum = minimumBytes;
            return;
        }
        if (responseBody.length == 0 || responseBody.length < minimumBytes) {
            return;
        }
        if (!Compression.varyCovers(responseHeaders.get("Vary"))) {
            responseHeaders.add("Vary", "Accept-Encoding");
        }
        if (!Compression.acceptsGzip(exchange.getRequestHeaders().get("Accept-Encoding"))) {
            return;
        }
        byte[] compressed = Compression.gzip(responseBody);
        if (compressed.length >= responseBody.length) {
            return;
        }
        responseBody = compressed;
        responseHeaders.set("Content-Encoding", "gzip");
        List<String> etag = responseHeaders.get("ETag");
        if (etag != null && etag.size() == 1 && ETags.valid(etag.get(0)) && !etag.get(0).startsWith("W/")) {
            // The bytes differ from the identity encoding, so a strong tag would be wrong.
            responseHeaders.set("ETag", "W/" + etag.get(0));
        }
    }

    /**
     * For a streamed file or resource that {@link #applyCompression(int)} found eligible:
     * once its length is known, adds {@code Vary: Accept-Encoding} and, if the client
     * accepts gzip, switches {@code target} to a gzip body of unknown length. A body of
     * unknown length, empty, or below the minimum is sent as is, without {@code Vary}.
     */
    private boolean negotiateStreamCompression(Headers target, long length) {
        int minimumBytes = streamCompressionMinimum;
        if (minimumBytes < 0 || length <= 0 || length < minimumBytes) {
            return false;
        }
        if (!Compression.varyCovers(target.get("Vary"))) {
            target.add("Vary", "Accept-Encoding");
        }
        if (!Compression.acceptsGzip(exchange.getRequestHeaders().get("Accept-Encoding"))) {
            return false;
        }
        target.set("Content-Encoding", "gzip");
        target.remove("Content-Length");
        List<String> etag = target.get("ETag");
        if (etag != null && etag.size() == 1 && ETags.valid(etag.get(0)) && !etag.get(0).startsWith("W/")) {
            target.set("ETag", "W/" + etag.get(0));
        }
        return true;
    }

    void securityHeaders(List<Map.Entry<String, String>> headers) {
        securityHeaders = Objects.requireNonNull(headers, "headers");
    }

    private void applyDefaultHeaders(Headers target) {
        for (Map.Entry<String, String> header : securityHeaders) {
            if (!target.containsKey(header.getKey())) {
                target.set(header.getKey(), header.getValue());
            }
        }
        if (requestId != null) {
            target.set(requestIdHeader, requestId);
        }
    }

    private Context response(byte[] body, String defaultContentType) {
        ensureMutable();
        if (responseSelected) {
            throw new IllegalStateException("a response body has already been selected");
        }
        if (bodyForbidden(status) && body.length > 0) {
            throw new IllegalStateException("status " + status + " must not include a response body");
        }
        if (defaultContentType != null && responseHeaders.getFirst("Content-Type") == null) {
            responseHeaders.set("Content-Type", defaultContentType);
        }
        responseBody = body;
        responseSelected = true;
        return this;
    }

    private List<String> queryValues(String name) {
        requireName(name, "query parameter");
        List<String> values = queryParameters().get(name);
        return values == null ? List.of() : values;
    }

    private Map<String, List<String>> queryParameters() {
        Map<String, List<String>> values = queryParameters;
        if (values == null) {
            synchronized (this) {
                values = queryParameters;
                if (values == null) {
                    values = immutableParameters(UrlEncoded.parse(uri().getRawQuery()));
                    queryParameters = values;
                }
            }
        }
        return values;
    }

    private Map<String, List<String>> formParameters() {
        FutureTask<Map<String, List<String>>> task = formParametersTask;
        if (task == null) {
            synchronized (this) {
                task = formParametersTask;
                if (task == null) {
                    task = new FutureTask<>(this::parseFormParameters);
                    formParametersTask = task;
                }
            }
        }
        task.run();
        return await(task, "form data parsing");
    }

    private Map<String, List<String>> parseFormParameters() {
        String type = contentType();
        String mediaType = type == null ? null : type.split(";", 2)[0].trim();
        return !"application/x-www-form-urlencoded".equalsIgnoreCase(mediaType)
                ? Map.of()
                : immutableParameters(UrlEncoded.parse(bodyBytes()));
    }

    private Map<String, List<String>> immutableParameters(Map<String, List<String>> values) {
        var copy = new LinkedHashMap<String, List<String>>();
        values.forEach((name, items) -> copy.put(name, List.copyOf(new ArrayList<>(items))));
        return Collections.unmodifiableMap(copy);
    }

    private long contentLength() {
        List<String> fields = headerAll("Content-Length");
        if (fields.isEmpty()) {
            return -1;
        }
        long result = -1;
        for (String field : fields) {
            for (String value : field.split(",", -1)) {
                String normalized = value.trim();
                if (normalized.isEmpty()
                        || normalized.chars().anyMatch(character -> character < '0' || character > '9')) {
                    throw new BadRequest("invalid Content-Length");
                }
                long length;
                try {
                    length = Long.parseLong(normalized);
                } catch (NumberFormatException exception) {
                    var badRequest = new BadRequest("invalid Content-Length");
                    badRequest.initCause(exception);
                    throw badRequest;
                }
                if (result >= 0 && result != length) {
                    throw new BadRequest("conflicting Content-Length headers");
                }
                result = length;
            }
        }
        return result;
    }

    private void ensureMutable() {
        if (committed) {
            throw new IllegalStateException("response is already committed");
        }
    }

    private static <T> T await(FutureTask<T> task, String operation) {
        try {
            return task.get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(operation + " was interrupted", exception);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(operation + " failed", cause);
        }
    }

    static long parseInteger(String value, long min, long max, String message) {
        int start = value.startsWith("+") || value.startsWith("-") ? 1 : 0;
        boolean valid = value.length() > start;
        for (int i = start; valid && i < value.length(); i++) {
            char c = value.charAt(i);
            valid = c >= '0' && c <= '9';
        }
        if (!valid) {
            throw new BadRequest(message);
        }
        long parsed;
        try {
            parsed = Long.parseLong(value);
        } catch (NumberFormatException exception) {
            var badRequest = new BadRequest(message);
            badRequest.initCause(exception);
            throw badRequest;
        }
        if (parsed < min || parsed > max) {
            throw new BadRequest(message);
        }
        return parsed;
    }

    private static void requireName(String value, String subject) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(subject + " must not be blank");
        }
    }

    private static void validateHeader(String name, String value) {
        validateHeaderName(name);
        Objects.requireNonNull(value, "header value");
        validateHeaderValue(value);
    }

    static void validateHeaderValue(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '\r' || character == '\n'
                    || character > 0xff || character == 0x7f
                    || character < 0x20 && character != '\t') {
                throw new IllegalArgumentException("header value contains an invalid character");
            }
        }
    }

    static void validateHeaderName(String name) {
        requireName(name, "header name");
        for (int index = 0; index < name.length(); index++) {
            char character = name.charAt(index);
            boolean token = character <= 0x7f && (Character.isLetterOrDigit(character)
                    || "!#$%&'*+-.^_`|~".indexOf(character) >= 0);
            if (!token) {
                throw new IllegalArgumentException("header name is not a valid HTTP token");
            }
        }
    }

    private static boolean bodyForbidden(int status) {
        return status == 204 || status == 205 || status == 304;
    }

    private static void closeQuietly(InputStream input) {
        if (input == null) {
            return;
        }
        try {
            input.close();
        } catch (IOException | RuntimeException ignored) {
            // The body is already chosen or discarded; a failing close changes nothing.
        }
    }

    /** A streamed body that failed after its headers were sent; the connection must be dropped. */
    static final class StreamAborted extends IllegalStateException {
        private final boolean clientGone;

        StreamAborted(boolean clientGone, Throwable cause) {
            super("streamed response was aborted after its headers were sent", cause);
            this.clientGone = clientGone;
        }

        boolean clientGone() {
            return clientGone;
        }
    }

    /**
     * The stream handed to a {@link StreamWriter}: {@code close()} only ends the writer's
     * output, writes after the writer returns fail, and a failed write to the client is
     * remembered so the abort can be logged as a disconnect.
     */
    private static final class StreamOutput extends OutputStream {
        private final OutputStream target;
        private final ReentrantLock lock = new ReentrantLock();
        private boolean open = true;
        private boolean clientGone;

        StreamOutput(OutputStream target) {
            this.target = target;
        }

        @Override
        public void write(int value) throws IOException {
            lock.lock();
            try {
                ensureOpen();
                try {
                    target.write(value);
                } catch (IOException failure) {
                    clientGone = true;
                    throw failure;
                }
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            lock.lock();
            try {
                ensureOpen();
                try {
                    target.write(bytes, offset, length);
                } catch (IOException failure) {
                    clientGone = true;
                    throw failure;
                }
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void flush() throws IOException {
            lock.lock();
            try {
                ensureOpen();
                try {
                    target.flush();
                } catch (IOException failure) {
                    clientGone = true;
                    throw failure;
                }
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void close() {
            lock.lock();
            try {
                open = false;
            } finally {
                lock.unlock();
            }
        }

        boolean clientGone() {
            lock.lock();
            try {
                return clientGone;
            } finally {
                lock.unlock();
            }
        }

        private void ensureOpen() throws IOException {
            if (!open) {
                throw new IOException("streamed response body is closed");
            }
        }
    }
}
