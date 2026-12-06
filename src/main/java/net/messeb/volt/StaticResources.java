package net.messeb.volt;

import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.jar.JarEntry;

/**
 * Serves class path resources below one root package directory, registered by
 * {@link Volt#staticResources(String, String, ClassLoader, RouteOption...)}.
 *
 * <p>It refuses the same request paths as {@link StaticFiles}, all with {@code 404}.
 * Resources in class path directories get the same real-path check as
 * {@code staticFiles}, so symbolic links that leave the root are refused; resources
 * in jar files are streamed from the jar. Any other URL scheme is refused.
 */
final class StaticResources implements Handler {
    private final String root;
    private final int rootDepth;
    private final ClassLoader loader;

    StaticResources(String root, ClassLoader loader) {
        this.root = normalizeRoot(root);
        this.rootDepth = this.root.split("/").length;
        this.loader = Objects.requireNonNull(loader, "loader");
        if (loader.getResource(this.root) == null && loader.getResource(this.root + "/") == null) {
            throw new IllegalArgumentException("static resources root not found on the class path: " + this.root);
        }
    }

    /** {@code /public/} and {@code public} both name {@code public}; the class path root is refused. */
    static String normalizeRoot(String root) {
        Objects.requireNonNull(root, "root");
        String value = root;
        if (value.startsWith("/")) {
            value = value.substring(1);
        }
        if (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty()) {
            throw new IllegalArgumentException("static resources root must not be the class path root");
        }
        for (String segment : value.split("/", -1)) {
            if (!StaticFiles.allowedSegment(segment)) {
                throw new IllegalArgumentException("static resources root contains an invalid segment: " + root);
            }
        }
        return value;
    }

    @Override
    public void handle(Context context) throws IOException {
        Resource resource = resolve(context.path("*"));
        context.header("X-Content-Type-Options", "nosniff");
        if (resource.lastModified() != null) {
            Instant lastModified = resource.lastModified().truncatedTo(ChronoUnit.SECONDS);
            context.header("Last-Modified", StaticFiles.HTTP_DATE.format(lastModified));
            if (StaticFiles.notModifiedSince(context.header("If-Modified-Since"), lastModified)) {
                context.status(304).empty();
                return;
            }
        }
        String type = StaticFiles.contentType(resource.name().substring(resource.name().lastIndexOf('/') + 1));
        if (resource.file() != null) {
            context.file(resource.file(), type);
        } else {
            context.resource(resource.url(), type);
        }
    }

    private record Resource(String name, Path file, URL url, Instant lastModified) {
    }

    /** The resource for the request, or {@link NotFound} for anything this handler refuses. */
    private Resource resolve(String wildcard) throws IOException {
        StringBuilder name = new StringBuilder(root);
        boolean directory = wildcard == null || wildcard.isEmpty() || wildcard.endsWith("/");
        if (wildcard != null && !wildcard.isEmpty()) {
            // One trailing slash names a directory, as in /docs/; any other empty segment is refused.
            String relative = wildcard.endsWith("/") ? wildcard.substring(0, wildcard.length() - 1) : wildcard;
            if (!relative.isEmpty()) {
                for (String segment : relative.split("/", -1)) {
                    if (!StaticFiles.allowedSegment(segment)) {
                        throw new NotFound(null);
                    }
                    name.append('/').append(segment);
                }
            }
        }

        if (!directory) {
            Resource resource = load(name.toString());
            if (resource != null) {
                return resource;
            }
        }
        // A directory, named with or without a trailing slash, serves its index.html.
        Resource index = load(name + "/" + StaticFiles.INDEX_FILE);
        if (index == null) {
            throw new NotFound(null);
        }
        return index;
    }

    /** The regular file or jar entry with this name, or {@code null} if there is none to serve. */
    private Resource load(String name) throws IOException {
        URL url = loader.getResource(name);
        if (url == null) {
            return null;
        }
        return switch (url.getProtocol()) {
            case "file" -> loadFile(name, url);
            case "jar" -> loadJarEntry(name, url);
            default -> null;
        };
    }

    private Resource loadFile(String name, URL url) throws IOException {
        Path path;
        try {
            path = Path.of(url.toURI());
        } catch (URISyntaxException | IllegalArgumentException exception) {
            return null;
        }
        // The root directory of this class path entry: the path minus the segments below the root.
        int below = name.split("/").length - rootDepth;
        Path rootDirectory = path;
        for (int level = 0; level < below && rootDirectory != null; level++) {
            rootDirectory = rootDirectory.getParent();
        }
        if (rootDirectory == null) {
            return null;
        }
        Path real;
        Path realRoot;
        BasicFileAttributes attributes;
        try {
            real = path.toRealPath();
            realRoot = rootDirectory.toRealPath();
            attributes = Files.readAttributes(real, BasicFileAttributes.class);
        } catch (NoSuchFileException exception) {
            return null;
        }
        // A symbolic link may point anywhere; only what really lies below the root is served.
        if (!attributes.isRegularFile() || !real.startsWith(realRoot)) {
            return null;
        }
        for (Path part : realRoot.relativize(real)) {
            if (part.toString().startsWith(".")) {
                return null;
            }
        }
        return new Resource(name, real, null, attributes.lastModifiedTime().toInstant());
    }

    private static Resource loadJarEntry(String name, URL url) throws IOException {
        URLConnection connection = url.openConnection();
        if (!(connection instanceof JarURLConnection jar)) {
            return null;
        }
        JarEntry entry;
        try {
            entry = jar.getJarEntry();
        } catch (IOException exception) {
            return null;
        }
        // Looking up "docs" can find the directory entry "docs/".
        if (entry == null || entry.isDirectory() || !entry.getName().equals(name)) {
            return null;
        }
        long time = entry.getTime();
        return new Resource(name, null, url, time > 0 ? Instant.ofEpochMilli(time) : null);
    }
}
