package net.messeb.volt;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CookieTest {

    @Test
    void readsRequestCookies() {
        try (var app = app().get("/", context -> context.text(context.cookie("session")
                + "|" + context.cookie("missing") + "|" + context.cookies()))) {
            var response = VoltTest.request(app)
                    .header("Cookie", "session=abc123; theme=\"dark\"; session=second")
                    .get("/");

            assertEquals(200, response.status());
            assertEquals("abc123|null|{session=abc123, theme=dark}", response.bodyString());
        }
    }

    @Test
    void readsCookiesFromSeveralCookieHeaders() {
        try (var app = app().get("/", context -> context.text(context.cookies().toString()))) {
            var response = VoltTest.request(app)
                    .addHeader("Cookie", "a=1")
                    .addHeader("Cookie", "b=2; a=3")
                    .get("/");

            assertEquals("{a=1, b=2}", response.bodyString());
        }
    }

    @Test
    void skipsMalformedPairsWithoutFailingTheRequest() {
        assertEquals(Map.of("ok", "1", "empty", ""), Context.parseCookies(List.of(
                "garbage; =novalue; bad name=x; ok=1; semi=a\\b; sp=a b; q=\"x;  empty=; ünï=1")));
        assertEquals(Map.of(), Context.parseCookies(null));
        assertEquals(Map.of(), Context.parseCookies(List.of("")));

        try (var app = app().get("/", context -> context.text(String.valueOf(context.cookie("x"))))) {
            var response = VoltTest.request(app).header("Cookie", ";;;=;x").get("/");
            assertEquals(200, response.status());
            assertEquals("null", response.bodyString());
        }
    }

    @Test
    void rejectsAnInvalidCookieNameToRead() {
        try (var app = app().get("/", context -> context.text(context.cookie("bad name")))) {
            assertEquals(500, VoltTest.request(app).get("/").status());
        }
    }

    @Test
    void setsCookiesWithSecureDefaults() {
        try (var app = app().get("/", context -> context
                .cookie("theme", "dark")
                .cookie(Cookie.of("session", "abc")
                        .secure(true)
                        .maxAge(Duration.ofHours(1))
                        .domain("example.com")
                        .path("/app")
                        .sameSite(Cookie.SameSite.STRICT))
                .text("ok"))) {
            var response = VoltTest.request(app).get("/");

            assertEquals(List.of(
                    "theme=dark; Path=/; HttpOnly; SameSite=Lax",
                    "session=abc; Path=/app; Domain=example.com; Max-Age=3600; Secure; HttpOnly; SameSite=Strict"),
                    response.headerAll("Set-Cookie"));
        }
    }

    @Test
    void optsOutOfDefaults() {
        assertEquals("a=b", Cookie.of("a", "b").path(null).httpOnly(false).sameSite(null).toSetCookieHeader());
        assertEquals("a=b; Path=/; Secure; HttpOnly; SameSite=None",
                Cookie.of("a", "b").secure(true).sameSite(Cookie.SameSite.NONE).toSetCookieHeader());
    }

    @Test
    void clearsCookies() {
        try (var app = app().get("/", context -> context
                .clearCookie("theme")
                .clearCookie(Cookie.of("__Host-session", "ignored").secure(true))
                .empty())) {
            var response = VoltTest.request(app).get("/");

            assertEquals(List.of(
                    "theme=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax",
                    "__Host-session=; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Lax"),
                    response.headerAll("Set-Cookie"));
        }
    }

    @Test
    void rejectsAttributeInjection() {
        for (String value : List.of("a;Domain=evil.example", "a b", "a,b", "\"a\"", "a\\b", "a\r\nX: y", "ü")) {
            assertThrows(IllegalArgumentException.class, () -> Cookie.of("name", value), value);
        }
        for (String name : List.of("", "a b", "a=b", "a;b", "(a)", "ü")) {
            assertThrows(IllegalArgumentException.class, () -> Cookie.of(name, "v"), name);
        }
        var cookie = Cookie.of("a", "b");
        assertThrows(IllegalArgumentException.class, () -> cookie.path("/x; Domain=evil"));
        assertThrows(IllegalArgumentException.class, () -> cookie.path("/x\r\n"));
        assertThrows(IllegalArgumentException.class, () -> cookie.path("relative"));
        assertThrows(IllegalArgumentException.class, () -> cookie.domain("evil; Secure"));
        assertThrows(IllegalArgumentException.class, () -> cookie.domain("a b"));
        assertThrows(IllegalArgumentException.class, () -> cookie.domain(""));
        assertThrows(IllegalArgumentException.class, () -> cookie.maxAge(Duration.ofSeconds(-1)));
        assertThrows(NullPointerException.class, () -> Cookie.of(null, "v"));
        assertThrows(NullPointerException.class, () -> Cookie.of("a", null));
    }

    @Test
    void limitsNameAndValueSize() {
        Cookie.of("a", "x".repeat(4095));
        assertThrows(IllegalArgumentException.class, () -> Cookie.of("a", "x".repeat(4096)));
    }

    @Test
    void enforcesSameSiteNoneAndPrefixRules() {
        assertThrows(IllegalStateException.class,
                () -> Cookie.of("a", "b").sameSite(Cookie.SameSite.NONE).toSetCookieHeader());
        assertThrows(IllegalStateException.class, () -> Cookie.of("__Secure-id", "b").toSetCookieHeader());
        assertThrows(IllegalStateException.class, () -> Cookie.of("__Host-id", "b").toSetCookieHeader());
        assertThrows(IllegalStateException.class,
                () -> Cookie.of("__host-id", "b").secure(true).path("/app").toSetCookieHeader());
        assertThrows(IllegalStateException.class,
                () -> Cookie.of("__Host-id", "b").secure(true).domain("example.com").toSetCookieHeader());
        assertEquals("__Secure-id=b; Path=/app; Secure; HttpOnly; SameSite=Lax",
                Cookie.of("__Secure-id", "b").secure(true).path("/app").toSetCookieHeader());
        assertEquals("__Host-id=b; Path=/; Secure; HttpOnly; SameSite=Lax",
                Cookie.of("__Host-id", "b").secure(true).toSetCookieHeader());
    }

    @Test
    void neverPutsTheValueInMessages() {
        String secret = "s3cr3t-token";
        var cookie = Cookie.of("__Host-session", secret);
        assertFalse(cookie.toString().contains(secret));
        var error = assertThrows(IllegalStateException.class, cookie::toSetCookieHeader);
        assertFalse(error.getMessage().contains(secret));
        var invalid = assertThrows(IllegalArgumentException.class, () -> Cookie.of("session", secret + ";"));
        assertFalse(invalid.getMessage().contains(secret));

        try (var app = app().get("/", context -> context.cookie(Cookie.of("__Host-session", secret)).text("ok"))) {
            var response = VoltTest.request(app).get("/");
            assertEquals(500, response.status());
            assertFalse(response.bodyString().contains(secret));
            assertTrue(response.headerAll("Set-Cookie").isEmpty());
        }
    }

    @Test
    void errorResponsesDropCookiesSetBeforeTheFailure() {
        try (var app = app().get("/", context -> {
            context.cookie("session", "abc");
            throw new IllegalStateException("boom");
        })) {
            var response = VoltTest.request(app).get("/");
            assertEquals(500, response.status());
            assertNull(response.header("Set-Cookie"));
        }
    }

    @Test
    void setsCookiesFromAfterMiddlewareAndRejectsNull() {
        try (var app = app()
                .after("/", context -> context.cookie("late", "1"))
                .get("/", context -> context.text("ok"))
                .get("/null", context -> context.cookie((Cookie) null).text("ok"))) {
            assertEquals(List.of("late=1; Path=/; HttpOnly; SameSite=Lax"),
                    VoltTest.request(app).get("/").headerAll("Set-Cookie"));
            assertEquals(500, VoltTest.request(app).get("/null").status());
        }
    }

    @Test
    void worksOverARealSocket() throws Exception {
        try (var app = app()
                .get("/login", context -> context.cookie("session", "abc").text("in"))
                .get("/me", context -> context.text(String.valueOf(context.cookie("session"))))
                .start()) {
            var client = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + app.localPort();

            HttpResponse<String> login = client.send(HttpRequest.newBuilder(URI.create(base + "/login")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(List.of("session=abc; Path=/; HttpOnly; SameSite=Lax"),
                    login.headers().allValues("Set-Cookie"));

            HttpResponse<String> me = client.send(HttpRequest.newBuilder(URI.create(base + "/me"))
                            .header("Cookie", "session=abc").build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals("abc", me.body());
        }
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
