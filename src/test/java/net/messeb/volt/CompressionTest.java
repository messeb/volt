package net.messeb.volt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompressionTest {
    private static final String LARGE = "volt ".repeat(400);

    @TempDir
    Path temp;

    @Test
    void gzipsALargeJsonBodyWhenTheClientAcceptsIt() {
        try (var app = app().compression().get("/items", context -> context.json(List.of(LARGE)))) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip, deflate, br").get("/items");
            assertEquals(200, response.status());
            assertEquals("gzip", response.header("Content-Encoding"));
            assertEquals("Accept-Encoding", response.header("Vary"));
            assertEquals("application/json; charset=utf-8", response.header("Content-Type"));
            assertTrue(response.bodyBytes().length < LARGE.length() / 10);
            assertEquals(Integer.toString(response.bodyBytes().length), response.header("Content-Length"));
            assertEquals("[\"" + LARGE + "\"]", gunzip(response.bodyBytes()));
        }
    }

    @Test
    void sendsIdentityButVariesWhenTheClientDoesNotAcceptGzip() {
        try (var app = app().compression().get("/", context -> context.text(LARGE))) {
            for (String field : List.of("", "br", "identity", "gzip;q=0", "gzip;q=0.000, *", "*;q=0", "deflate")) {
                var response = VoltTest.request(app).header("Accept-Encoding", field).get("/");
                assertNull(response.header("Content-Encoding"), field);
                assertEquals("Accept-Encoding", response.header("Vary"), field);
                assertEquals(LARGE, response.bodyString(), field);
            }
            var missing = VoltTest.request(app).get("/");
            assertNull(missing.header("Content-Encoding"));
            assertEquals("Accept-Encoding", missing.header("Vary"));
            assertEquals(LARGE, missing.bodyString());
        }
    }

    @Test
    void negotiatesWeightsWildcardsAndCaseStrictly() {
        for (String field : List.of("gzip", "GZIP", "x-gzip", "*", "gzip;q=0.001", "gzip; q=1.000",
                "gzip ;Q=0.5", "br;q=1, gzip;q=0.1", ",, gzip ,", "*;q=0.5, br", "gzip;q=0, gzip;q=1")) {
            assertTrue(Compression.acceptsGzip(List.of(field)), field);
        }
        assertTrue(Compression.acceptsGzip(List.of("br", "gzip")));
        for (String field : List.of("", "identity", "gzip;q=0", "gzip;q=0.0, *", "*;q=0", "*, gzip;q=0",
                "gzip;q=1.1", "gzip;q=2", "gzip;q=0.1234", "gzip;q=", "gzip;level=9", "gzip;q=0.5;x=1",
                "gzip garbage", "gzip;q=.5", "gzip;q=-1", "gzïp", "gzip/1", "\"gzip\"")) {
            assertFalse(Compression.acceptsGzip(List.of(field)), field);
        }
        assertFalse(Compression.acceptsGzip(List.of("gzip", "br;q=x")));
        assertFalse(Compression.acceptsGzip(null));
        assertFalse(Compression.acceptsGzip(List.of()));
    }

    @Test
    void compressesOnlyTextLikeTypes() {
        for (String type : List.of("text/plain", "text/html; charset=utf-8", "TEXT/CSV", "application/json",
                "application/problem+json", "application/xml", "application/atom+xml", "application/javascript",
                "image/svg+xml", " Application/JSON ;charset=utf-8")) {
            assertTrue(Compression.compressible(type), type);
        }
        for (String type : List.of("image/png", "application/zip", "application/gzip", "application/octet-stream",
                "video/mp4", "font/woff2", "text/", "application/+jsonx", "image/png+xml")) {
            assertFalse(Compression.compressible(type), type);
        }
        assertFalse(Compression.compressible(null));

        try (var app = app().compression()
                .get("/png", context -> context.bytes(LARGE.getBytes(StandardCharsets.UTF_8), "image/png"))
                .get("/empty", context -> context.empty())) {
            var png = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/png");
            assertNull(png.header("Content-Encoding"));
            assertNull(png.header("Vary"));
            assertEquals(LARGE, png.bodyString());
            var empty = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/empty");
            assertNull(empty.header("Content-Encoding"));
            assertEquals(0, empty.bodyBytes().length);
        }
    }

    @Test
    void respectsTheMinimumSize() {
        try (var app = app().compression().get("/{size}",
                context -> context.text("a".repeat(Integer.parseInt(context.path("size")))))) {
            var small = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/1023");
            assertNull(small.header("Content-Encoding"));
            assertNull(small.header("Vary"));
            var exact = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/1024");
            assertEquals("gzip", exact.header("Content-Encoding"));
            assertEquals("a".repeat(1024), gunzip(exact.bodyBytes()));
        }
        try (var app = app().compression(0).get("/", context -> context.text("a".repeat(64)))) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/");
            assertEquals("gzip", response.header("Content-Encoding"));
            assertEquals("a".repeat(64), gunzip(response.bodyBytes()));
        }
    }

    @Test
    void keepsTheIdentityBodyWhenGzipIsNotSmaller() {
        byte[] random = new byte[2048];
        new Random(42).nextBytes(random);
        try (var app = app().compression(0)
                .get("/tiny", context -> context.text("ab"))
                .get("/random", context -> context.bytes(random, "text/plain"))) {
            var tiny = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/tiny");
            assertNull(tiny.header("Content-Encoding"));
            assertEquals("Accept-Encoding", tiny.header("Vary"));
            assertEquals("ab", tiny.bodyString());
            var noise = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/random");
            assertNull(noise.header("Content-Encoding"));
            assertArrayEquals(random, noise.bodyBytes());
        }
    }

    @Test
    void handlerCanOptOutWithNoTransformOrItsOwnEncoding() {
        byte[] alreadyGzipped = Compression.gzip(LARGE.getBytes(StandardCharsets.UTF_8));
        try (var app = app().compression()
                .get("/secret", context -> context.header("Cache-Control", "private, No-Transform").text(LARGE))
                .get("/own", context -> context.header("Content-Encoding", "gzip")
                        .bytes(alreadyGzipped, "text/plain"))) {
            var secret = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/secret");
            assertNull(secret.header("Content-Encoding"));
            assertNull(secret.header("Vary"));
            assertEquals(LARGE, secret.bodyString());
            var own = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/own");
            assertEquals(List.of("gzip"), own.headerAll("Content-Encoding"));
            assertArrayEquals(alreadyGzipped, own.bodyBytes());
            assertNull(own.header("Vary"));
        }
    }

    @Test
    void appendsToAnExistingVaryOnlyWhenNeeded() {
        try (var app = app().compression()
                .get("/origin", context -> context.addHeader("Vary", "Origin").text(LARGE))
                .get("/covered", context -> context.header("Vary", "origin, accept-encoding").text(LARGE))
                .get("/star", context -> context.header("Vary", "*").text(LARGE))) {
            var origin = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/origin");
            assertEquals(List.of("Origin", "Accept-Encoding"), origin.headerAll("Vary"));
            assertEquals("gzip", origin.header("Content-Encoding"));
            var covered = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/covered");
            assertEquals(List.of("origin, accept-encoding"), covered.headerAll("Vary"));
            var star = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/star");
            assertEquals(List.of("*"), star.headerAll("Vary"));
            assertEquals("gzip", star.header("Content-Encoding"));
        }
    }

    @Test
    void compressesErrorsAndOtherMethodsButNotBodylessStatuses() {
        try (var app = app().compression()
                .post("/items", context -> context.status(201).json(List.of(LARGE)))
                .get("/fail", context -> {
                    throw new HttpException(422, LARGE);
                })
                .get("/none", context -> context.status(204))) {
            var created = VoltTest.request(app).header("Accept-Encoding", "gzip").post("/items");
            assertEquals(201, created.status());
            assertEquals("gzip", created.header("Content-Encoding"));
            var failed = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/fail");
            assertEquals(422, failed.status());
            assertEquals("gzip", failed.header("Content-Encoding"));
            assertTrue(gunzip(failed.bodyBytes()).contains(LARGE));
            var none = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/none");
            assertEquals(204, none.status());
            assertNull(none.header("Content-Encoding"));
            assertEquals(0, none.bodyBytes().length);
        }
    }

    @Test
    void headAnnouncesTheCompressedLengthWithoutABody() {
        try (var app = app().compression().get("/", context -> context.text(LARGE))) {
            var get = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/");
            var head = VoltTest.request(app).header("Accept-Encoding", "gzip").head("/");
            assertEquals("gzip", head.header("Content-Encoding"));
            assertEquals(get.header("Content-Length"), head.header("Content-Length"));
            assertEquals(0, head.bodyBytes().length);
        }
    }

    @Test
    void worksWithETags() {
        try (var app = app().etags().compression()
                .get("/generated", context -> context.text(LARGE))
                .get("/strong", context -> context.header("ETag", "\"v7\"").text(LARGE))) {
            var first = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/generated");
            String tag = first.header("ETag");
            assertTrue(tag.startsWith("W/\""));
            assertEquals("gzip", first.header("Content-Encoding"));

            var notModified = VoltTest.request(app).header("Accept-Encoding", "gzip")
                    .header("If-None-Match", tag).get("/generated");
            assertEquals(304, notModified.status());
            assertNull(notModified.header("Content-Encoding"));
            assertEquals(0, notModified.bodyBytes().length);

            var strong = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/strong");
            assertEquals("W/\"v7\"", strong.header("ETag"));
            var identity = VoltTest.request(app).get("/strong");
            assertEquals("\"v7\"", identity.header("ETag"));
            var revalidated = VoltTest.request(app).header("Accept-Encoding", "gzip")
                    .header("If-None-Match", "W/\"v7\"").get("/strong");
            assertEquals(304, revalidated.status());
        }
    }

    @Test
    void leavesStaticFilesAlone() throws Exception {
        Files.writeString(temp.resolve("app.js"), LARGE);
        try (var app = app().compression().staticFiles("/", temp)) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/app.js");
            assertEquals(200, response.status());
            assertNull(response.header("Content-Encoding"));
            assertEquals(LARGE, response.bodyString());
        }
    }

    @Test
    void isOffByDefault() {
        try (var app = app().get("/", context -> context.text(LARGE))) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/");
            assertNull(response.header("Content-Encoding"));
            assertNull(response.header("Vary"));
            assertEquals(LARGE, response.bodyString());
        }
    }

    @Test
    void validatesConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> app().compression(-1));
        try (var app = app().compression(10).compression(5000).get("/", context -> context.text(LARGE))) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/");
            assertNull(response.header("Content-Encoding"), "a later call replaces the minimum");
        }
        try (var app = app().start()) {
            assertThrows(IllegalStateException.class, app::compression);
            assertThrows(IllegalStateException.class, () -> app.compression(0));
        }
    }

    @Test
    void parsesCacheControlAndVaryLists() {
        assertTrue(Compression.noTransform(List.of("max-age=60", "no-transform")));
        assertTrue(Compression.noTransform(List.of("public, NO-TRANSFORM , max-age=1")));
        assertFalse(Compression.noTransform(List.of("no-transformer, no-store")));
        assertFalse(Compression.noTransform(null));
        assertTrue(Compression.varyCovers(List.of("Origin", "accept-encoding")));
        assertFalse(Compression.varyCovers(List.of("Accept-Encodings, Origin")));
        assertFalse(Compression.varyCovers(null));
    }

    @Test
    void decodesOverARealSocket() throws Exception {
        try (var app = app().compression().get("/items", context -> context.json(List.of(LARGE))).start()) {
            var client = HttpClient.newHttpClient();
            URI uri = URI.create("http://127.0.0.1:" + app.localPort() + "/items");
            HttpResponse<byte[]> gzipped = client.send(HttpRequest.newBuilder(uri)
                            .header("Accept-Encoding", "gzip").build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, gzipped.statusCode());
            assertEquals("gzip", gzipped.headers().firstValue("Content-Encoding").orElseThrow());
            assertEquals(Long.toString(gzipped.body().length),
                    gzipped.headers().firstValue("Content-Length").orElseThrow());
            assertEquals("[\"" + LARGE + "\"]", gunzip(gzipped.body()));

            HttpResponse<String> plain = client.send(HttpRequest.newBuilder(uri).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(plain.headers().firstValue("Content-Encoding").isEmpty());
            assertEquals("[\"" + LARGE + "\"]", plain.body());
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
