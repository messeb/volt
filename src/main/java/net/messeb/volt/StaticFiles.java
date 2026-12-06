package net.messeb.volt;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Serves regular files below one root directory, registered by
 * {@link Volt#staticFiles(String, Path, RouteOption...)}.
 *
 * <p>Everything that is refused answers {@code 404}, so a client cannot tell a
 * missing file from a forbidden one: path segments that are empty, {@code .},
 * {@code ..}, or start with a dot, segments with a backslash, colon, or NUL, and
 * anything whose real path, after following symbolic links, is outside the root.
 */
final class StaticFiles implements Handler {
    static final String INDEX_FILE = "index.html";

    private static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";
    static final DateTimeFormatter HTTP_DATE =
            DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC);
    private static final Map<String, String> CONTENT_TYPES = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("htm", "text/html; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("mjs", "text/javascript; charset=utf-8"),
            Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("map", "application/json; charset=utf-8"),
            Map.entry("txt", "text/plain; charset=utf-8"),
            Map.entry("csv", "text/csv; charset=utf-8"),
            Map.entry("md", "text/markdown; charset=utf-8"),
            Map.entry("xml", "application/xml; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("avif", "image/avif"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("woff", "font/woff"),
            Map.entry("woff2", "font/woff2"),
            Map.entry("ttf", "font/ttf"),
            Map.entry("otf", "font/otf"),
            Map.entry("pdf", "application/pdf"),
            Map.entry("wasm", "application/wasm"),
            Map.entry("mp3", "audio/mpeg"),
            Map.entry("mp4", "video/mp4"),
            Map.entry("webm", "video/webm"));

    private final Path root;

    StaticFiles(Path directory) {
        Objects.requireNonNull(directory, "directory");
        if (!Files.isDirectory(directory)) {
            throw new IllegalArgumentException("static files directory does not exist or is not a directory: "
                    + directory);
        }
        try {
            root = directory.toRealPath();
        } catch (IOException exception) {
            throw new IllegalArgumentException("static files directory cannot be resolved: " + directory, exception);
        }
    }

    @Override
    public void handle(Context context) throws IOException {
        Path file = resolve(context.path("*"));
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(file, BasicFileAttributes.class);
        } catch (NoSuchFileException exception) {
            throw new NotFound(null);
        }
        if (!attributes.isRegularFile()) {
            throw new NotFound(null);
        }

        Instant lastModified = attributes.lastModifiedTime().toInstant().truncatedTo(ChronoUnit.SECONDS);
        context.header("Last-Modified", HTTP_DATE.format(lastModified));
        context.header("X-Content-Type-Options", "nosniff");
        if (notModifiedSince(context.header("If-Modified-Since"), lastModified)) {
            context.status(304).empty();
            return;
        }
        context.file(file, contentType(file));
    }

    /** The real path of the requested file, or {@link NotFound} for anything this handler refuses. */
    private Path resolve(String wildcard) throws IOException {
        Path target = root;
        if (wildcard != null && !wildcard.isEmpty()) {
            // One trailing slash names a directory, as in /docs/; any other empty segment is refused.
            String relative = wildcard.endsWith("/") ? wildcard.substring(0, wildcard.length() - 1) : wildcard;
            for (String segment : relative.split("/", -1)) {
                if (!allowedSegment(segment)) {
                    throw new NotFound(null);
                }
                try {
                    target = target.resolve(segment);
                } catch (InvalidPathException exception) {
                    throw new NotFound(null);
                }
            }
        }
        if (Files.isDirectory(target)) {
            target = target.resolve(INDEX_FILE);
        }
        Path real;
        try {
            real = target.toRealPath();
        } catch (NoSuchFileException exception) {
            throw new NotFound(null);
        }
        // A symbolic link may point anywhere; only what really lies below the root is served.
        if (!real.startsWith(root) || hiddenBelowRoot(real)) {
            throw new NotFound(null);
        }
        return real;
    }

    private boolean hiddenBelowRoot(Path real) {
        for (Path part : root.relativize(real)) {
            if (part.toString().startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    static boolean allowedSegment(String segment) {
        if (segment.isEmpty() || segment.charAt(0) == '.') {
            return false;
        }
        for (int index = 0; index < segment.length(); index++) {
            char character = segment.charAt(index);
            if (character == '\\' || character == ':' || character == '\0' || character == '/') {
                return false;
            }
        }
        return true;
    }

    static boolean notModifiedSince(String header, Instant lastModified) {
        if (header == null) {
            return false;
        }
        try {
            Instant since = Instant.from(HTTP_DATE.parse(header.trim()));
            return !lastModified.isAfter(since);
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    static String contentType(Path file) {
        return contentType(file.getFileName().toString());
    }

    /** The content type for a file name, from its extension. */
    static String contentType(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return DEFAULT_CONTENT_TYPE;
        }
        return CONTENT_TYPES.getOrDefault(name.substring(dot + 1).toLowerCase(Locale.ROOT), DEFAULT_CONTENT_TYPE);
    }
}
