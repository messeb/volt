package net.messeb.volt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class StaticFilesTest {
    @TempDir
    Path temp;

    @Test
    void servesFilesWithContentTypeLengthAndSecurityHeaders() throws IOException {
        Path root = site();
        try (var app = app().staticFiles("/assets", root)) {
            var response = VoltTest.request(app).get("/assets/css/site.css");

            assertEquals(200, response.status());
            assertEquals("body { color: red; }", response.bodyString());
            assertEquals("text/css; charset=utf-8", response.header("Content-Type"));
            assertEquals("20", response.header("Content-Length"));
            assertEquals("nosniff", response.header("X-Content-Type-Options"));
            assertEquals("Thu, 1 Jan 2026 00:00:00 GMT", response.header("Last-Modified"));
        }
    }

    @Test
    void servesIndexHtmlForTheRootAndForDirectories() throws IOException {
        Path root = site();
        try (var app = app().staticFiles("/", root)) {
            var client = VoltTest.request(app);

            assertEquals("<h1>home</h1>", client.get("/").bodyString());
            assertEquals("text/html; charset=utf-8", client.get("/").header("Content-Type"));
            assertEquals("<h1>docs</h1>", client.get("/docs").bodyString());
            assertEquals("<h1>docs</h1>", client.get("/docs/").bodyString());
            assertEquals(404, client.get("/css").status(), "no directory listing without index.html");
        }
    }

    @Test
    void servesThePrefixItselfAsTheIndex() throws IOException {
        Path root = site();
        try (var app = app().staticFiles("/site", root)) {
            assertEquals("<h1>home</h1>", VoltTest.request(app).get("/site").bodyString());
            assertEquals("<h1>home</h1>", VoltTest.request(app).get("/site/").bodyString());
        }
    }

    @Test
    void unknownExtensionsAreOctetStream() throws IOException {
        Path root = site();
        Files.writeString(root.resolve("data.bin"), "raw");
        Files.writeString(root.resolve("README"), "plain");
        try (var app = app().staticFiles("/files", root)) {
            assertEquals("application/octet-stream",
                    VoltTest.request(app).get("/files/data.bin").header("Content-Type"));
            assertEquals("application/octet-stream",
                    VoltTest.request(app).get("/files/README").header("Content-Type"));
        }
    }

    @Test
    void missingFilesAre404() throws IOException {
        try (var app = app().staticFiles("/assets", site())) {
            var response = VoltTest.request(app).get("/assets/missing.js");

            assertEquals(404, response.status());
            assertFalse(response.bodyString().contains(temp.toString()), "must not reveal the directory");
        }
    }

    @Test
    void refusesTraversalInEveryEncoding() throws IOException {
        Path root = site();
        Files.writeString(temp.resolve("secret.txt"), "top secret");
        try (var app = app().staticFiles("/assets", root)) {
            var client = VoltTest.request(app);
            for (String path : new String[] {
                    "/assets/../secret.txt",
                    "/assets/%2e%2e/secret.txt",
                    "/assets/%2E%2E/secret.txt",
                    "/assets/..%2Fsecret.txt",
                    "/assets/css/..%2F..%2Fsecret.txt",
                    "/assets/..%5Csecret.txt",
                    "/assets/./index.html",
                    "/assets//index.html",
                    "/assets/index.html%00.png",
                    "/assets/C:%5Csecret.txt",
            }) {
                var response = VoltTest.request(app).get(path);
                assertEquals(404, response.status(), path);
                assertFalse(response.bodyString().contains("top secret"), path);
            }
            assertEquals(200, client.get("/assets/index.html").status());
        }
    }

    @Test
    void neverServesDotfilesOrDotDirectories() throws IOException {
        Path root = site();
        Files.writeString(root.resolve(".env"), "DB_PASSWORD=hunter2");
        Files.createDirectories(root.resolve(".git"));
        Files.writeString(root.resolve(".git/config"), "[core]");
        try (var app = app().staticFiles("/", root)) {
            var client = VoltTest.request(app);
            assertEquals(404, client.get("/.env").status());
            assertEquals(404, client.get("/%2Eenv").status());
            assertEquals(404, client.get("/.git/config").status());
        }
    }

    @Test
    void refusesSymbolicLinksThatLeaveTheDirectory() throws IOException {
        Path root = site();
        Path outside = Files.writeString(temp.resolve("outside.txt"), "outside");
        Path inside = root.resolve("link.txt");
        Path insideTarget = root.resolve("css/site.css");
        Path insideLink = root.resolve("style.css");
        try {
            Files.createSymbolicLink(inside, outside);
            Files.createSymbolicLink(insideLink, insideTarget);
        } catch (UnsupportedOperationException | IOException exception) {
            assumeTrue(false, "symbolic links are not supported here");
        }
        try (var app = app().staticFiles("/", root)) {
            assertEquals(404, VoltTest.request(app).get("/link.txt").status());
            assertEquals(200, VoltTest.request(app).get("/style.css").status(), "links inside the root work");
        }
    }

    @Test
    void answersNotModifiedForAFreshIfModifiedSince() throws IOException {
        try (var app = app().staticFiles("/assets", site())) {
            var fresh = VoltTest.request(app)
                    .header("If-Modified-Since", "Thu, 1 Jan 2026 00:00:00 GMT")
                    .get("/assets/index.html");
            assertEquals(304, fresh.status());
            assertEquals(0, fresh.bodyBytes().length);
            assertEquals("Thu, 1 Jan 2026 00:00:00 GMT", fresh.header("Last-Modified"));

            var stale = VoltTest.request(app)
                    .header("If-Modified-Since", "Wed, 31 Dec 2025 23:59:59 GMT")
                    .get("/assets/index.html");
            assertEquals(200, stale.status());

            var invalid = VoltTest.request(app)
                    .header("If-Modified-Since", "yesterday")
                    .get("/assets/index.html");
            assertEquals(200, invalid.status());
        }
    }

    @Test
    void headSendsHeadersWithoutTheBodyAndOtherMethodsAre405() throws IOException {
        try (var app = app().staticFiles("/assets", site())) {
            var head = VoltTest.request(app).head("/assets/css/site.css");
            assertEquals(200, head.status());
            assertEquals("20", head.header("Content-Length"));
            assertEquals(0, head.bodyBytes().length);

            assertEquals(405, VoltTest.request(app).post("/assets/css/site.css").status());
        }
    }

    @Test
    void defaultAuthenticationProtectsFilesUnlessTheRouteOptsOut() throws IOException {
        Path root = site();
        try (var app = app()
                .apiKey("X-Api-Key", "key"::equals)
                .staticFiles("/private", root)
                .staticFiles("/public", root, Auth.none())) {
            var client = VoltTest.request(app);
            assertEquals(401, client.get("/private/index.html").status());
            assertEquals(200, VoltTest.request(app).header("X-Api-Key", "key").get("/private/index.html").status());
            assertEquals(200, client.get("/public/index.html").status());
        }
    }

    @Test
    void moreSpecificRoutesUnderThePrefixWin() throws IOException {
        try (var app = app()
                .staticFiles("/", site())
                .get("/api/health", context -> context.text("ok"))) {
            assertEquals("ok", VoltTest.request(app).get("/api/health").bodyString());
            assertEquals("<h1>home</h1>", VoltTest.request(app).get("/").bodyString());
        }
    }

    @Test
    void rejectsInvalidConfiguration() throws IOException {
        Path root = site();
        try (var app = app()) {
            assertThrows(NullPointerException.class, () -> app.staticFiles("/assets", null));
            assertThrows(IllegalArgumentException.class, () -> app.staticFiles("/assets", temp.resolve("missing")));
            assertThrows(IllegalArgumentException.class,
                    () -> app.staticFiles("/assets", root.resolve("index.html")));
            assertThrows(IllegalArgumentException.class, () -> app.staticFiles("assets", root));
            assertThrows(IllegalArgumentException.class, () -> app.staticFiles("/assets/", root));
            assertThrows(IllegalArgumentException.class, () -> app.staticFiles("/assets/*", root));
            assertThrows(IllegalArgumentException.class, () -> app.staticFiles("/{name}", root));
            app.staticFiles("/assets", root);
            assertThrows(IllegalArgumentException.class, () -> app.staticFiles("/assets", root), "duplicate route");
            app.start();
            assertThrows(IllegalStateException.class, () -> app.staticFiles("/more", root));
        }
    }

    @Test
    void streamsLargeFilesOverTheNetwork() throws Exception {
        Path root = site();
        byte[] content = new byte[300_000];
        new Random(42).nextBytes(content);
        Files.write(root.resolve("large.png"), content);
        try (var app = app().staticFiles("/assets", root, Auth.none()).start()) {
            HttpResponse<byte[]> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + app.localPort() + "/assets/large.png")).build(),
                    HttpResponse.BodyHandlers.ofByteArray());

            assertEquals(200, response.statusCode());
            assertEquals("image/png", response.headers().firstValue("Content-Type").orElseThrow());
            assertArrayEquals(content, response.body());
        }
    }

    @Test
    void refusesRawTraversalOverTheNetwork() throws Exception {
        Path root = site();
        Files.writeString(temp.resolve("secret.txt"), "top secret");
        try (var app = app().staticFiles("/assets", root).start();
             var socket = new Socket("127.0.0.1", app.localPort())) {
            OutputStream output = socket.getOutputStream();
            output.write(("GET /assets/../secret.txt HTTP/1.1\r\nHost: localhost\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.flush();
            InputStream input = socket.getInputStream();
            String raw = new String(input.readAllBytes(), StandardCharsets.ISO_8859_1);

            assertTrue(raw.startsWith("HTTP/1.1 404"), raw);
            assertFalse(raw.contains("top secret"));
        }
    }

    @Test
    void contentTypesForCommonExtensions() {
        assertEquals("text/javascript; charset=utf-8", StaticFiles.contentType(Path.of("app.JS")));
        assertEquals("image/svg+xml", StaticFiles.contentType(Path.of("logo.svg")));
        assertEquals("font/woff2", StaticFiles.contentType(Path.of("font.woff2")));
        assertEquals("application/octet-stream", StaticFiles.contentType(Path.of("archive.")));
    }

    /** {@code index.html}, {@code css/site.css}, {@code docs/index.html}, dated 2026-01-01. */
    private Path site() throws IOException {
        Path root = Files.createDirectories(temp.resolve("public"));
        write(root.resolve("index.html"), "<h1>home</h1>");
        write(Files.createDirectories(root.resolve("css")).resolve("site.css"), "body { color: red; }");
        write(Files.createDirectories(root.resolve("docs")).resolve("index.html"), "<h1>docs</h1>");
        return root;
    }

    private static void write(Path file, String content) throws IOException {
        Files.writeString(file, content);
        Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2026-01-01T00:00:00Z")));
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
