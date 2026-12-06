package net.messeb.volt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ETagTest {

    @TempDir
    Path temp;

    @Test
    void tagsAndAnswersAMatchingRequestWith304() throws Exception {
        try (var app = app().etags().get("/items", context -> context.json(Map.of("id", 1)))) {
            var first = VoltTest.request(app).get("/items");
            assertEquals(200, first.status());
            String tag = first.header("ETag");
            assertEquals(expectedTag("{\"id\":1}"), tag);

            var second = VoltTest.request(app).header("If-None-Match", tag).get("/items");
            assertEquals(304, second.status());
            assertEquals(0, second.bodyBytes().length);
            assertEquals(tag, second.header("ETag"));
            assertNull(second.header("Content-Type"));
            assertNull(second.header("Content-Length"));
        }
    }

    @Test
    void sendsTheBodyWhenTheTagDoesNotMatch() {
        try (var app = app().etags().get("/", context -> context.text("v2"))) {
            var response = VoltTest.request(app).header("If-None-Match", expectedTag("v1")).get("/");
            assertEquals(200, response.status());
            assertEquals("v2", response.bodyString());
            assertEquals(expectedTag("v2"), response.header("ETag"));
            assertEquals("text/plain; charset=utf-8", response.header("Content-Type"));
        }
    }

    @Test
    void comparesWeaklyAndAcceptsListsAndStar() {
        String tag = expectedTag("hello");
        String opaque = tag.substring(2);
        try (var app = app().etags().get("/", context -> context.text("hello"))) {
            for (String field : List.of(
                    tag,
                    opaque,
                    "*",
                    " * ",
                    "\"other\", " + tag,
                    "W/\"a,b\" ,\t" + opaque + " ,",
                    "\"x\"," + tag)) {
                assertEquals(304, VoltTest.request(app).header("If-None-Match", field).get("/").status(), field);
            }
            var split = VoltTest.request(app)
                    .addHeader("If-None-Match", "\"other\"")
                    .addHeader("If-None-Match", tag)
                    .get("/");
            assertEquals(304, split.status());
        }
    }

    @Test
    void malformedIfNoneMatchNeverMatchesAndNeverFails() {
        String tag = expectedTag("hello");
        String opaque = tag.substring(2);
        String bare = opaque.substring(1, opaque.length() - 1);
        try (var app = app().etags().get("/", context -> context.text("hello"))) {
            for (String field : List.of(
                    "",
                    ",",
                    bare,
                    "W/" + bare,
                    opaque.substring(0, opaque.length() - 1),
                    "*, " + tag,
                    tag + " junk",
                    "\"x\";" + tag,
                    tag + " " + tag,
                    "w/" + opaque,
                    "\"a b\", " + tag,
                    "\"a\tb\", " + tag)) {
                var response = VoltTest.request(app).header("If-None-Match", field).get("/");
                assertEquals(200, response.status(), field);
                assertEquals("hello", response.bodyString(), field);
            }
        }
    }

    @Test
    void headUsesTheSameTag() {
        String tag = expectedTag("page");
        try (var app = app().etags().get("/", context -> context.text("page"))) {
            var head = VoltTest.request(app).head("/");
            assertEquals(200, head.status());
            assertEquals(tag, head.header("ETag"));
            assertEquals(304, VoltTest.request(app).header("If-None-Match", tag).head("/").status());
        }
    }

    @Test
    void differentBodiesGetDifferentTagsAndEqualBodiesTheSame() {
        try (var app = app().etags().get("/{value}", context -> context.text(context.path("value")))) {
            String a = VoltTest.request(app).get("/a").header("ETag");
            String b = VoltTest.request(app).get("/b").header("ETag");
            assertNotEquals(a, b);
            assertEquals(a, VoltTest.request(app).get("/a").header("ETag"));
        }
        try (var app = app().etags().get("/", context -> context.empty())) {
            assertEquals(expectedTag(""), VoltTest.request(app).get("/").header("ETag"));
        }
    }

    @Test
    void keepsAHandlerTagAndComparesIt() {
        try (var app = app().etags()
                .get("/strong", context -> context.header("ETag", "\"v7\"").text("seven"))
                .get("/bad", context -> context.header("ETag", "v7").text("seven"))) {
            var plain = VoltTest.request(app).get("/strong");
            assertEquals("\"v7\"", plain.header("ETag"));
            assertEquals(304, VoltTest.request(app).header("If-None-Match", "\"v7\"").get("/strong").status());
            assertEquals(304, VoltTest.request(app).header("If-None-Match", "W/\"v7\"").get("/strong").status());
            assertEquals(200, VoltTest.request(app).header("If-None-Match", "\"v8\"").get("/strong").status());

            var bad = VoltTest.request(app).header("If-None-Match", "v7").get("/bad");
            assertEquals(200, bad.status());
            assertEquals("v7", bad.header("ETag"));
            assertEquals("seven", bad.bodyString());
        }
    }

    @Test
    void keepsOtherHeadersOn304() {
        String tag = expectedTag("me");
        try (var app = app().etags().requestIds().securityHeaders()
                .get("/", context -> context.header("Cache-Control", "no-cache")
                        .cookie("seen", "1")
                        .text("me"))) {
            var response = VoltTest.request(app).header("If-None-Match", tag).get("/");
            assertEquals(304, response.status());
            assertEquals("no-cache", response.header("Cache-Control"));
            assertEquals(List.of("seen=1; Path=/; HttpOnly; SameSite=Lax"), response.headerAll("Set-Cookie"));
            assertEquals("nosniff", response.header("X-Content-Type-Options"));
            assertTrue(response.header("X-Request-Id") != null);
        }
    }

    @Test
    void leavesOtherResponsesAlone() throws Exception {
        Files.writeString(temp.resolve("file.txt"), "static");
        try (var app = app().etags()
                .post("/", context -> context.text("posted"))
                .get("/created", context -> context.status(201).text("new"))
                .get("/moved", context -> context.redirect("/"))
                .get("/fail", context -> {
                    throw new BadRequest("no");
                })
                .staticFiles("/static", temp)) {
            String any = "*";
            var post = VoltTest.request(app).header("If-None-Match", any).post("/");
            assertEquals(200, post.status());
            assertNull(post.header("ETag"));

            var created = VoltTest.request(app).header("If-None-Match", any).get("/created");
            assertEquals(201, created.status());
            assertNull(created.header("ETag"));

            var moved = VoltTest.request(app).header("If-None-Match", any).get("/moved");
            assertEquals(302, moved.status());
            assertNull(moved.header("ETag"));

            var failed = VoltTest.request(app).header("If-None-Match", any).get("/fail");
            assertEquals(400, failed.status());
            assertNull(failed.header("ETag"));

            var missing = VoltTest.request(app).header("If-None-Match", any).get("/nope");
            assertEquals(404, missing.status());
            assertNull(missing.header("ETag"));

            var file = VoltTest.request(app).header("If-None-Match", any).get("/static/file.txt");
            assertEquals(200, file.status());
            assertEquals("static", file.bodyString());
            assertNull(file.header("ETag"));
        }
    }

    @Test
    void isOffByDefault() {
        try (var app = app().get("/", context -> context.text("hello"))) {
            var response = VoltTest.request(app).header("If-None-Match", "*").get("/");
            assertEquals(200, response.status());
            assertNull(response.header("ETag"));
        }
    }

    @Test
    void cannotBeEnabledAfterStart() {
        try (var app = app().start()) {
            assertThrows(IllegalStateException.class, app::etags);
        }
    }

    @Test
    void parsesTagsStrictly() {
        assertTrue(ETags.valid("\"\""));
        assertTrue(ETags.valid("W/\"x\""));
        assertTrue(ETags.valid("\"a,b\""));
        assertFalse(ETags.valid(null));
        assertFalse(ETags.valid(""));
        assertFalse(ETags.valid("x"));
        assertFalse(ETags.valid("\"x"));
        assertFalse(ETags.valid("\"x\" "));
        assertFalse(ETags.valid("\"x\"y"));
        assertFalse(ETags.valid("\"a\"b\""));
        assertFalse(ETags.valid("\"€\""));
        assertFalse(ETags.noneMatchHits(null, "\"x\""));
        assertFalse(ETags.noneMatchHits(List.of(), "\"x\""));
        assertFalse(ETags.noneMatchHits(List.of("*"), "x"));
        assertFalse(ETags.noneMatchHits(List.of("*", "\"x\""), "\"x\""));
        assertFalse(ETags.noneMatchHits(List.of("\"\u0001\", \"x\""), "\"x\""));
        assertTrue(ETags.noneMatchHits(List.of("\"x\""), "W/\"x\""));
    }

    @Test
    void worksOverARealSocket() throws Exception {
        try (var app = app().etags().get("/items", context -> context.json(List.of(1, 2, 3))).start()) {
            var client = HttpClient.newHttpClient();
            URI uri = URI.create("http://127.0.0.1:" + app.localPort() + "/items");

            HttpResponse<String> first = client.send(HttpRequest.newBuilder(uri).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, first.statusCode());
            String tag = first.headers().firstValue("ETag").orElseThrow();
            assertEquals(expectedTag("[1,2,3]"), tag);

            HttpResponse<String> second = client.send(HttpRequest.newBuilder(uri)
                            .header("If-None-Match", tag).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(304, second.statusCode());
            assertEquals("", second.body());
            assertEquals(tag, second.headers().firstValue("ETag").orElseThrow());

            HttpResponse<String> third = client.send(HttpRequest.newBuilder(uri).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals("[1,2,3]", third.body());
        }
    }

    private static String expectedTag(String body) {
        try {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            byte[] hash = Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(bytes), 16);
            return "W/\"" + Integer.toHexString(bytes.length) + "-"
                    + Base64.getUrlEncoder().withoutPadding().encodeToString(hash) + "\"";
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
