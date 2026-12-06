package net.messeb.volt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class StaticResourcesTest {
    private static final FileTime JAN_1 = FileTime.from(Instant.parse("2026-01-01T00:00:00Z"));
    private static final String JAN_1_HTTP = "Thu, 1 Jan 2026 00:00:00 GMT";

    @TempDir
    Path temp;

    @Test
    void servesJarResourcesWithContentTypeLengthAndSecurityHeaders() throws IOException {
        try (var loader = jarLoader(site());
             var app = app().staticResources("/assets", "public", loader)) {
            var response = VoltTest.request(app).get("/assets/css/site.css");

            assertEquals(200, response.status());
            assertEquals("body { color: red; }", response.bodyString());
            assertEquals("text/css; charset=utf-8", response.header("Content-Type"));
            assertEquals("20", response.header("Content-Length"));
            assertEquals("nosniff", response.header("X-Content-Type-Options"));
            assertEquals(JAN_1_HTTP, response.header("Last-Modified"));
        }
    }

    @Test
    void servesClassPathDirectoryResources() throws IOException {
        try (var loader = directoryLoader(site());
             var app = app().staticResources("/assets", "/public/", loader)) {
            var response = VoltTest.request(app).get("/assets/css/site.css");

            assertEquals(200, response.status());
            assertEquals("body { color: red; }", response.bodyString());
            assertEquals("text/css; charset=utf-8", response.header("Content-Type"));
            assertEquals(JAN_1_HTTP, response.header("Last-Modified"));
        }
    }

    @Test
    void servesIndexHtmlForTheRootAndForDirectoriesFromJarsAndDirectories() throws IOException {
        Map<String, String> site = site();
        try (var jar = jarLoader(site); var directory = directoryLoader(site)) {
            for (ClassLoader loader : new ClassLoader[] {jar, directory}) {
                try (var app = app().staticResources("/", "public", loader)) {
                    var client = VoltTest.request(app);
                    assertEquals("<h1>home</h1>", client.get("/").bodyString(), loader.toString());
                    assertEquals("text/html; charset=utf-8", client.get("/").header("Content-Type"));
                    assertEquals("<h1>docs</h1>", client.get("/docs").bodyString());
                    assertEquals("<h1>docs</h1>", client.get("/docs/").bodyString());
                    assertEquals(404, client.get("/css").status(), "no listing without index.html");
                    assertEquals(404, client.get("/css/").status(), "no listing without index.html");
                }
            }
        }
    }

    @Test
    void neverServesResourcesOutsideTheRoot() throws IOException {
        Map<String, String> site = site();
        site.put("secret.properties", "password=hunter2");
        site.put("net/example/App.class", "classbytes");
        site.put("public/.env", "DB_PASSWORD=hunter2");
        site.put("public/.git/config", "[core]");
        try (var jar = jarLoader(site); var directory = directoryLoader(site)) {
            for (ClassLoader loader : new ClassLoader[] {jar, directory}) {
                try (var app = app().staticResources("/assets", "public", loader)) {
                    for (String path : new String[] {
                            "/assets/../secret.properties",
                            "/assets/%2e%2e/secret.properties",
                            "/assets/%2E%2E/net/example/App.class",
                            "/assets/..%2Fsecret.properties",
                            "/assets/css/..%2F..%2Fsecret.properties",
                            "/assets/..%5Csecret.properties",
                            "/assets/./index.html",
                            "/assets//index.html",
                            "/assets/index.html%00.png",
                            "/assets/C:%5Csecret.properties",
                            "/assets/.env",
                            "/assets/%2Eenv",
                            "/assets/.git/config",
                            "/assets/missing.js",
                    }) {
                        var response = VoltTest.request(app).get(path);
                        assertEquals(404, response.status(), path);
                        assertFalse(response.bodyString().contains("hunter2"), path);
                        assertFalse(response.bodyString().contains("classbytes"), path);
                    }
                    assertEquals(200, VoltTest.request(app).get("/assets/index.html").status());
                }
            }
        }
    }

    @Test
    void refusesSymbolicLinksThatLeaveTheRootDirectory() throws IOException {
        Path classes = writeDirectory(site());
        Path outside = Files.writeString(temp.resolve("outside.txt"), "outside");
        try {
            Files.createSymbolicLink(classes.resolve("public/link.txt"), outside);
            Files.createSymbolicLink(classes.resolve("public/style.css"), classes.resolve("public/css/site.css"));
            Files.createSymbolicLink(classes.resolve("public/up.txt"), classes.resolve("secret.properties"));
        } catch (UnsupportedOperationException | IOException exception) {
            assumeTrue(false, "symbolic links are not supported here");
        }
        Files.writeString(classes.resolve("secret.properties"), "password=hunter2");
        try (var loader = new URLClassLoader(new URL[] {classes.toUri().toURL()}, null);
             var app = app().staticResources("/", "public", loader)) {
            assertEquals(404, VoltTest.request(app).get("/link.txt").status());
            assertEquals(404, VoltTest.request(app).get("/up.txt").status());
            assertEquals(200, VoltTest.request(app).get("/style.css").status(), "links inside the root work");
        }
    }

    @Test
    void answersNotModifiedForAFreshIfModifiedSince() throws IOException {
        try (var loader = jarLoader(site()); var app = app().staticResources("/assets", "public", loader)) {
            var fresh = VoltTest.request(app).header("If-Modified-Since", JAN_1_HTTP).get("/assets/index.html");
            assertEquals(304, fresh.status());
            assertEquals(0, fresh.bodyBytes().length);
            assertEquals(JAN_1_HTTP, fresh.header("Last-Modified"));

            var stale = VoltTest.request(app)
                    .header("If-Modified-Since", "Wed, 31 Dec 2025 23:59:59 GMT")
                    .get("/assets/index.html");
            assertEquals(200, stale.status());
            assertEquals(200, VoltTest.request(app).header("If-Modified-Since", "yesterday")
                    .get("/assets/index.html").status());
        }
    }

    @Test
    void headSendsHeadersWithoutTheBodyAndOtherMethodsAre405() throws IOException {
        try (var loader = jarLoader(site()); var app = app().staticResources("/assets", "public", loader)) {
            var head = VoltTest.request(app).head("/assets/css/site.css");
            assertEquals(200, head.status());
            assertEquals("20", head.header("Content-Length"));
            assertEquals(0, head.bodyBytes().length);

            assertEquals(405, VoltTest.request(app).post("/assets/css/site.css").status());
        }
    }

    @Test
    void defaultAuthenticationProtectsResourcesUnlessTheRouteOptsOut() throws IOException {
        try (var loader = jarLoader(site());
             var app = app()
                     .apiKey("X-Api-Key", "key"::equals)
                     .staticResources("/private", "public", loader)
                     .staticResources("/public", "public", loader, Auth.none())) {
            assertEquals(401, VoltTest.request(app).get("/private/index.html").status());
            assertEquals(200, VoltTest.request(app).header("X-Api-Key", "key").get("/private/index.html").status());
            assertEquals(200, VoltTest.request(app).get("/public/index.html").status());
        }
    }

    @Test
    void usesTheContextClassLoaderByDefault() throws IOException {
        try (var app = app().staticResources("/web", "volt-static-test")) {
            var response = VoltTest.request(app).get("/web/hello.txt");
            assertEquals(200, response.status());
            assertEquals("hello from the class path\n", response.bodyString());
            assertEquals("text/plain; charset=utf-8", response.header("Content-Type"));
            assertEquals(404, VoltTest.request(app).get("/web/../net/messeb/volt/Volt.class").status());
        }
    }

    @Test
    void rejectsInvalidConfiguration() throws IOException {
        try (var loader = jarLoader(site()); var app = app()) {
            assertThrows(NullPointerException.class, () -> app.staticResources("/assets", null, loader));
            assertThrows(NullPointerException.class,
                    () -> app.staticResources("/assets", "public", (ClassLoader) null));
            for (String root : new String[] {"", "/", "//", ".", "..", "../public", "public/../x", "a//b",
                    ".hidden", "a\\b", "c:public"}) {
                assertThrows(IllegalArgumentException.class, () -> app.staticResources("/assets", root, loader), root);
            }
            // A class path directory resolves "" and "public/.." to the class path root itself.
            Map<String, String> site = site();
            site.put(".hidden/x.txt", "x");
            try (var directory = directoryLoader(site)) {
                for (String root : new String[] {"", "/", ".", "public/..", "public/.", ".hidden"}) {
                    assertThrows(IllegalArgumentException.class,
                            () -> app.staticResources("/classpath", root, directory), root);
                }
            }
            assertThrows(IllegalArgumentException.class, () -> app.staticResources("/assets", "missing", loader));
            assertThrows(IllegalArgumentException.class, () -> app.staticResources("assets", "public", loader));
            assertThrows(IllegalArgumentException.class, () -> app.staticResources("/assets/", "public", loader));
            assertThrows(IllegalArgumentException.class, () -> app.staticResources("/assets/*", "public", loader));
            assertThrows(IllegalArgumentException.class, () -> app.staticResources("/{name}", "public", loader));
            app.staticResources("/assets", "public", loader);
            assertThrows(IllegalArgumentException.class,
                    () -> app.staticResources("/assets", "public", loader), "duplicate route");
            app.start();
            assertThrows(IllegalStateException.class, () -> app.staticResources("/more", "public", loader));
        }
    }

    @Test
    void normalizesTheRoot() {
        assertEquals("public", StaticResources.normalizeRoot("/public/"));
        assertEquals("static/web", StaticResources.normalizeRoot("static/web"));
    }

    @Test
    void streamsLargeJarResourcesOverTheNetwork() throws Exception {
        byte[] content = new byte[300_000];
        new Random(42).nextBytes(content);
        Path jar = writeJar(site(), Map.of("public/large.png", content));
        try (var loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null);
             var app = app().staticResources("/assets", "public", loader, Auth.none()).start()) {
            HttpResponse<byte[]> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + app.localPort() + "/assets/large.png")).build(),
                    HttpResponse.BodyHandlers.ofByteArray());

            assertEquals(200, response.statusCode());
            assertEquals("image/png", response.headers().firstValue("Content-Type").orElseThrow());
            assertEquals("300000", response.headers().firstValue("Content-Length").orElseThrow());
            assertArrayEquals(content, response.body());
        }
    }

    @Test
    void refusesRawTraversalOverTheNetwork() throws Exception {
        Map<String, String> site = site();
        site.put("secret.properties", "password=hunter2");
        try (var loader = jarLoader(site);
             var app = app().staticResources("/assets", "public", loader).start();
             var socket = new Socket("127.0.0.1", app.localPort())) {
            OutputStream output = socket.getOutputStream();
            output.write(("GET /assets/../secret.properties HTTP/1.1\r\nHost: localhost\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.flush();
            InputStream input = socket.getInputStream();
            String raw = new String(input.readAllBytes(), StandardCharsets.ISO_8859_1);

            assertTrue(raw.startsWith("HTTP/1.1 404"), raw);
            assertFalse(raw.contains("hunter2"));
        }
    }

    /** {@code public/index.html}, {@code public/css/site.css}, {@code public/docs/index.html}. */
    private static Map<String, String> site() {
        var site = new LinkedHashMap<String, String>();
        site.put("public/index.html", "<h1>home</h1>");
        site.put("public/css/site.css", "body { color: red; }");
        site.put("public/docs/index.html", "<h1>docs</h1>");
        return site;
    }

    private URLClassLoader jarLoader(Map<String, String> entries) throws IOException {
        return new URLClassLoader(new URL[] {writeJar(entries, Map.of()).toUri().toURL()}, null);
    }

    private URLClassLoader directoryLoader(Map<String, String> entries) throws IOException {
        return new URLClassLoader(new URL[] {writeDirectory(entries).toUri().toURL()}, null);
    }

    private int jars;

    /** A jar with directory entries, as Maven and Gradle build them. */
    private Path writeJar(Map<String, String> text, Map<String, byte[]> binary) throws IOException {
        var entries = new LinkedHashMap<String, byte[]>();
        text.forEach((name, content) -> entries.put(name, content.getBytes(StandardCharsets.UTF_8)));
        entries.putAll(binary);
        Path jar = temp.resolve("app-" + (jars++) + ".jar");
        var written = new HashSet<String>();
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (var entry : entries.entrySet()) {
                String name = entry.getKey();
                for (int slash = name.indexOf('/'); slash >= 0; slash = name.indexOf('/', slash + 1)) {
                    String directory = name.substring(0, slash + 1);
                    if (written.add(directory)) {
                        var directoryEntry = new JarEntry(directory);
                        directoryEntry.setLastModifiedTime(JAN_1);
                        output.putNextEntry(directoryEntry);
                        output.closeEntry();
                    }
                }
                var jarEntry = new JarEntry(name);
                jarEntry.setLastModifiedTime(JAN_1);
                output.putNextEntry(jarEntry);
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return jar;
    }

    private Path writeDirectory(Map<String, String> entries) throws IOException {
        Path classes = Files.createTempDirectory(temp, "classes");
        for (var entry : entries.entrySet()) {
            Path file = classes.resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue());
            Files.setLastModifiedTime(file, JAN_1);
        }
        return classes;
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
