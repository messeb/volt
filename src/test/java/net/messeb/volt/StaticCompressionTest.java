package net.messeb.volt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class StaticCompressionTest {
    private static final String LARGE = "console.log('volt');\n".repeat(200);

    @TempDir
    Path temp;

    @Test
    void gzipsEligibleStaticFilesAndKeepsTheirHeaders() throws IOException {
        Files.writeString(temp.resolve("app.js"), LARGE);
        try (var app = app().compression().securityHeaders().staticFiles("/", temp)) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip, br").get("/app.js");

            assertEquals(200, response.status());
            assertEquals("gzip", response.header("Content-Encoding"));
            assertEquals("Accept-Encoding", response.header("Vary"));
            assertNull(response.header("Content-Length"));
            assertEquals("text/javascript; charset=utf-8", response.header("Content-Type"));
            assertEquals("nosniff", response.header("X-Content-Type-Options"));
            assertEquals("DENY", response.header("X-Frame-Options"));
            assertEquals(StaticFiles.HTTP_DATE.format(
                    Files.getLastModifiedTime(temp.resolve("app.js")).toInstant().truncatedTo(
                            java.time.temporal.ChronoUnit.SECONDS)), response.header("Last-Modified"));
            assertEquals(LARGE, gunzip(response.bodyBytes()));
        }
    }

    @Test
    void sendsIdentityWhenTheClientDoesNotAcceptGzip() throws IOException {
        Files.writeString(temp.resolve("app.js"), LARGE);
        try (var app = app().compression().staticFiles("/", temp)) {
            for (String acceptEncoding : new String[] {null, "br", "gzip;q=0, *", "gzip;q=x", "identity"}) {
                var request = VoltTest.request(app);
                if (acceptEncoding != null) {
                    request.header("Accept-Encoding", acceptEncoding);
                }
                var response = request.get("/app.js");
                assertNull(response.header("Content-Encoding"), String.valueOf(acceptEncoding));
                assertEquals(Integer.toString(LARGE.length()), response.header("Content-Length"));
                assertEquals("Accept-Encoding", response.header("Vary"), "the response could have been gzipped");
                assertEquals(LARGE, response.bodyString());
            }
        }
    }

    @Test
    void leavesSmallEmptyAndIneligibleFilesAlone() throws IOException {
        Files.writeString(temp.resolve("small.css"), "body{}");
        Files.writeString(temp.resolve("empty.txt"), "");
        Files.write(temp.resolve("logo.png"), LARGE.getBytes(StandardCharsets.UTF_8));
        Files.write(temp.resolve("data.bin"), LARGE.getBytes(StandardCharsets.UTF_8));
        try (var app = app().compression().staticFiles("/", temp)) {
            for (String path : new String[] {"/small.css", "/empty.txt", "/logo.png", "/data.bin"}) {
                var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get(path);
                assertEquals(200, response.status(), path);
                assertNull(response.header("Content-Encoding"), path);
                assertNull(response.header("Vary"), path);
                assertEquals(Long.toString(Files.size(temp.resolve(path.substring(1)))),
                        response.header("Content-Length"), path);
            }
        }
        try (var app = app().compression(0).staticFiles("/", temp)) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/small.css");
            assertEquals("gzip", response.header("Content-Encoding"), "a minimum of 0 compresses small files");
            assertEquals("body{}", gunzip(response.bodyBytes()));
            assertNull(VoltTest.request(app).header("Accept-Encoding", "gzip").get("/empty.txt")
                    .header("Content-Encoding"));
        }
    }

    @Test
    void headAnswersWithTheHeadersOfTheGzippedGet() throws IOException {
        Files.writeString(temp.resolve("app.js"), LARGE);
        try (var app = app().compression().staticFiles("/", temp)) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").head("/app.js");
            assertEquals(200, response.status());
            assertEquals("gzip", response.header("Content-Encoding"));
            assertEquals("Accept-Encoding", response.header("Vary"));
            assertNull(response.header("Content-Length"));
            assertEquals(0, response.bodyBytes().length);
        }
    }

    @Test
    void notModifiedStaysBodyless() throws IOException {
        Files.writeString(temp.resolve("app.js"), LARGE);
        try (var app = app().compression().staticFiles("/", temp)) {
            String lastModified = VoltTest.request(app).get("/app.js").header("Last-Modified");
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip")
                    .header("If-Modified-Since", lastModified).get("/app.js");
            assertEquals(304, response.status());
            assertNull(response.header("Content-Encoding"));
            assertEquals(0, response.bodyBytes().length);
        }
    }

    @Test
    void respectsNoTransformAndAnExistingContentEncoding() throws IOException {
        Files.writeString(temp.resolve("app.js"), LARGE);
        Files.writeString(temp.resolve("pre.js"), LARGE);
        try (var app = app().compression()
                .before("/app.js", context -> context.header("Cache-Control", "public, no-transform"))
                .before("/pre.js", context -> context.header("Content-Encoding", "identity"))
                .staticFiles("/", temp)) {
            var noTransform = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/app.js");
            assertNull(noTransform.header("Content-Encoding"));
            assertEquals(LARGE, noTransform.bodyString());

            var encoded = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/pre.js");
            assertEquals("identity", encoded.header("Content-Encoding"));
            assertEquals(LARGE, encoded.bodyString());
        }
    }

    @Test
    void weakensAStrongEtagSetForAStaticFile() throws IOException {
        Files.writeString(temp.resolve("app.js"), LARGE);
        try (var app = app().compression()
                .before("/app.js", context -> context.header("ETag", "\"v1\""))
                .staticFiles("/", temp)) {
            assertEquals("W/\"v1\"", VoltTest.request(app).header("Accept-Encoding", "gzip").get("/app.js")
                    .header("ETag"));
            assertEquals("\"v1\"", VoltTest.request(app).get("/app.js").header("ETag"));
        }
    }

    @Test
    void keepsTraversalAndDotfileProtection() throws IOException {
        Files.writeString(temp.resolve(".env"), "SECRET=hunter2 ".repeat(100));
        Path site = Files.createDirectory(temp.resolve("site"));
        try (var app = app().compression(0).staticFiles("/", site)) {
            for (String path : new String[] {"/../.env", "/%2E%2E/.env", "/.env"}) {
                var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get(path);
                assertEquals(404, response.status(), path);
                assertEquals(-1, response.bodyString().indexOf("hunter2"), path);
            }
        }
    }

    @Test
    void isOffWithoutCompression() throws IOException {
        Files.writeString(temp.resolve("app.js"), LARGE);
        try (var app = app().staticFiles("/", temp)) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/app.js");
            assertNull(response.header("Content-Encoding"));
            assertNull(response.header("Vary"));
            assertEquals(LARGE, response.bodyString());
        }
    }

    @Test
    void gzipsClassPathResourcesFromJarsAndDirectories() throws IOException {
        Path jar = temp.resolve("app.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("public/"));
            output.closeEntry();
            output.putNextEntry(new JarEntry("public/app.js"));
            output.write(LARGE.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            output.putNextEntry(new JarEntry("public/logo.png"));
            output.write(LARGE.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        Path classes = Files.createDirectories(temp.resolve("classes/public"));
        Files.writeString(classes.resolve("app.js"), LARGE);

        for (Path root : new Path[] {jar, temp.resolve("classes")}) {
            try (var loader = new URLClassLoader(new URL[] {root.toUri().toURL()}, null);
                 var app = app().compression().staticResources("/", "public", loader)) {
                var gzipped = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/app.js");
                assertEquals(200, gzipped.status(), root.toString());
                assertEquals("gzip", gzipped.header("Content-Encoding"), root.toString());
                assertEquals("Accept-Encoding", gzipped.header("Vary"));
                assertNull(gzipped.header("Content-Length"));
                assertEquals(LARGE, gunzip(gzipped.bodyBytes()));

                var plain = VoltTest.request(app).get("/app.js");
                assertNull(plain.header("Content-Encoding"));
                assertEquals(Integer.toString(LARGE.length()), plain.header("Content-Length"));
                assertEquals(LARGE, plain.bodyString());
            }
        }
        try (var loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null);
             var app = app().compression().staticResources("/", "public", loader)) {
            var image = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/logo.png");
            assertNull(image.header("Content-Encoding"));
            assertNull(image.header("Vary"));
        }
    }

    @Test
    void streamsLargeFilesOverARealSocket() throws Exception {
        // Several read buffers' worth, so the gzip stream spans many chunks.
        var builder = new StringBuilder();
        for (int line = 0; builder.length() < 600_000; line++) {
            builder.append("export const value").append(line).append(" = ").append(line * 31).append(";\n");
        }
        String large = builder.toString();
        Files.writeString(temp.resolve("bundle.js"), large);
        try (var app = app().compression().staticFiles("/assets", temp).start()) {
            var client = HttpClient.newHttpClient();
            URI uri = URI.create("http://127.0.0.1:" + app.localPort() + "/assets/bundle.js");
            HttpResponse<byte[]> gzipped = client.send(HttpRequest.newBuilder(uri)
                    .header("Accept-Encoding", "gzip").build(), HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, gzipped.statusCode());
            assertEquals("gzip", gzipped.headers().firstValue("Content-Encoding").orElseThrow());
            assertEquals(large, gunzip(gzipped.body()));

            HttpResponse<String> plain = client.send(HttpRequest.newBuilder(uri).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(Integer.toString(large.length()),
                    plain.headers().firstValue("Content-Length").orElseThrow());
            assertEquals(large, plain.body());

            HttpResponse<Void> head = client.send(HttpRequest.newBuilder(uri)
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .header("Accept-Encoding", "gzip").build(), HttpResponse.BodyHandlers.discarding());
            assertEquals(200, head.statusCode());
            assertEquals("gzip", head.headers().firstValue("Content-Encoding").orElseThrow());
        }
    }

    private static String gunzip(byte[] body) {
        try (var input = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
