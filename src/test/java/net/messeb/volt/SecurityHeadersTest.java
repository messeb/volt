package net.messeb.volt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SecurityHeadersTest {
    private static final Map<String, String> DEFAULTS = Map.of(
            "X-Content-Type-Options", "nosniff",
            "X-Frame-Options", "DENY",
            "Referrer-Policy", "no-referrer",
            "Cross-Origin-Opener-Policy", "same-origin",
            "Cross-Origin-Resource-Policy", "same-origin");

    @TempDir
    Path root;

    @Test
    void addsTheDefaultHeadersToANormalResponse() {
        try (var app = app().securityHeaders().get("/", context -> context.json(Map.of("ok", true)))) {
            var response = VoltTest.request(app).get("/");

            assertEquals(200, response.status());
            assertDefaults(response);
            assertNull(response.header("Content-Security-Policy"));
            assertNull(response.header("Strict-Transport-Security"));
        }
    }

    @Test
    void sendsNoSecurityHeadersUnlessEnabled() {
        try (var app = app().get("/", context -> context.text("ok"))) {
            var response = VoltTest.request(app).get("/");

            DEFAULTS.keySet().forEach(name -> assertNull(response.header(name), name));
        }
    }

    @Test
    void addsTheHeadersToEveryErrorResponse() {
        try (var app = app()
                .securityHeaders()
                .maxRequestHeaders(3, 10_000)
                .apiKey("X-Api-Key", "key"::equals)
                .get("/boom", context -> {
                    context.header("X-Frame-Options", "SAMEORIGIN");
                    throw new IllegalStateException("internal detail");
                })
                .get("/teapot", context -> {
                    throw new HttpException(418, "short and stout");
                })
                .get("/mapped", context -> {
                    throw new java.util.NoSuchElementException();
                })
                .exception(java.util.NoSuchElementException.class,
                        (error, context) -> context.status(404).text("gone"))) {
            var request = VoltTest.request(app).header("X-Api-Key", "key");
            assertDefaults(request.get("/missing"), 404);
            assertDefaults(request.post("/boom"), 405);
            // The handler's own header is reset with the failed response, so the default returns.
            assertDefaults(request.get("/boom"), 500);
            assertDefaults(request.get("/teapot"), 418);
            assertDefaults(request.get("/mapped"), 404);
            assertDefaults(VoltTest.request(app).get("/boom"), 401);
            assertDefaults(VoltTest.request(app)
                    .header("A", "1")
                    .header("B", "2")
                    .header("C", "3")
                    .header("D", "4")
                    .get("/boom"), 431);
        }
    }

    @Test
    void addsTheHeadersToStaticFilesAndNotModifiedResponses() throws Exception {
        Files.writeString(root.resolve("app.js"), "console.log(1)");
        try (var app = app().securityHeaders().staticFiles("/assets", root)) {
            var response = VoltTest.request(app).get("/assets/app.js");
            assertDefaults(response, 200);

            var notModified = VoltTest.request(app)
                    .header("If-Modified-Since", response.header("Last-Modified"))
                    .get("/assets/app.js");
            assertDefaults(notModified, 304);
        }
    }

    @Test
    void addsTheHeadersToResourcesAndHeadRequests() {
        try (var app = app()
                .securityHeaders()
                .staticResources("/", "volt-static-test", Auth.none())) {
            assertDefaults(VoltTest.request(app).get("/hello.txt"), 200);
            assertDefaults(VoltTest.request(app).get("/missing.txt"), 404);
        }
        try (var app = app().securityHeaders().get("/", context -> context.text("ok"))) {
            assertDefaults(VoltTest.request(app).head("/"), 200);
        }
    }

    @Test
    void keepsAHeaderThatTheResponseAlreadySets() {
        try (var app = app()
                .securityHeaders()
                .after("/framed", context -> context.header("Cross-Origin-Resource-Policy", "cross-origin"))
                .get("/framed", context -> context.header("x-frame-options", "SAMEORIGIN").text("ok"))) {
            var response = VoltTest.request(app).get("/framed");

            assertEquals(List.of("SAMEORIGIN"), response.headerAll("X-Frame-Options"));
            assertEquals(List.of("cross-origin"), response.headerAll("Cross-Origin-Resource-Policy"));
            assertEquals("nosniff", response.header("X-Content-Type-Options"));
        }
    }

    @Test
    void appliesACustomPolicy() {
        var policy = SecurityHeaders.defaults()
                .contentSecurityPolicy("default-src 'self'")
                .strictTransportSecurity(Duration.ofDays(365), true)
                .without("cross-origin-resource-policy")
                .header("Permissions-Policy", "camera=()")
                .header("x-frame-options", "SAMEORIGIN");
        try (var app = app().securityHeaders(policy).get("/", context -> context.text("ok"))) {
            var response = VoltTest.request(app).get("/");

            assertEquals("default-src 'self'", response.header("Content-Security-Policy"));
            assertEquals("max-age=31536000; includeSubDomains", response.header("Strict-Transport-Security"));
            assertEquals("camera=()", response.header("Permissions-Policy"));
            assertEquals(List.of("SAMEORIGIN"), response.headerAll("X-Frame-Options"));
            assertNull(response.header("Cross-Origin-Resource-Policy"));
        }
    }

    @Test
    void aLaterCallReplacesThePolicy() {
        try (var app = app()
                .securityHeaders()
                .securityHeaders(SecurityHeaders.none().header("X-Content-Type-Options", "nosniff"))
                .get("/", context -> context.text("ok"))) {
            var response = VoltTest.request(app).get("/");

            assertEquals("nosniff", response.header("X-Content-Type-Options"));
            assertNull(response.header("X-Frame-Options"));
        }
    }

    @Test
    void policiesAreImmutableCopies() {
        var defaults = SecurityHeaders.defaults();
        var changed = defaults.without("X-Frame-Options");

        assertEquals(DEFAULTS, defaults.headers());
        assertEquals(4, changed.headers().size());
        assertSame(changed, changed.without("X-Frame-Options"));
        assertThrows(UnsupportedOperationException.class, () -> defaults.headers().put("A", "b"));
        assertEquals(Map.of(), SecurityHeaders.none().headers());
    }

    @Test
    void formatsStrictTransportSecurity() {
        assertEquals("max-age=0", SecurityHeaders.none()
                .strictTransportSecurity(Duration.ZERO, false).headers().get("Strict-Transport-Security"));
        assertEquals("max-age=86400", SecurityHeaders.none()
                .strictTransportSecurity(Duration.ofDays(1), false).headers().get("Strict-Transport-Security"));
        assertThrows(IllegalArgumentException.class,
                () -> SecurityHeaders.none().strictTransportSecurity(Duration.ofSeconds(-1), true));
        assertThrows(NullPointerException.class,
                () -> SecurityHeaders.none().strictTransportSecurity(null, true));
    }

    @Test
    void rejectsHeaderInjectionAndInvalidNames() {
        var policy = SecurityHeaders.none();
        assertThrows(IllegalArgumentException.class, () -> policy.header("X-A", "ok\r\nSet-Cookie: s=1"));
        assertThrows(IllegalArgumentException.class, () -> policy.header("X-A", "ok\nx"));
        assertThrows(IllegalArgumentException.class, () -> policy.header("X-A", "nul\u0000"));
        assertThrows(IllegalArgumentException.class, () -> policy.contentSecurityPolicy("a\rb"));
        assertThrows(IllegalArgumentException.class, () -> policy.header("X A", "v"));
        assertThrows(IllegalArgumentException.class, () -> policy.header("X:A", "v"));
        assertThrows(IllegalArgumentException.class, () -> policy.header("", "v"));
        assertThrows(IllegalArgumentException.class, () -> policy.header("X-A", " "));
        assertThrows(IllegalArgumentException.class, () -> policy.without("bad name"));
        assertThrows(NullPointerException.class, () -> policy.header("X-A", null));
    }

    @Test
    void refusesFramingHeaders() {
        var policy = SecurityHeaders.none();
        for (String name : List.of("Content-Length", "transfer-encoding", "CONNECTION")) {
            assertThrows(IllegalArgumentException.class, () -> policy.header(name, "1"), name);
        }
    }

    @Test
    void cannotBeChangedAfterStartAndRejectsNull() {
        assertThrows(NullPointerException.class, () -> app().securityHeaders(null));
        try (var app = app().get("/", context -> context.text("ok")).start()) {
            assertThrows(IllegalStateException.class, app::securityHeaders);
            assertThrows(IllegalStateException.class,
                    () -> app.securityHeaders(SecurityHeaders.defaults()));
        }
    }

    @Test
    void worksOverARealSocket() throws Exception {
        try (var app = app()
                .securityHeaders()
                .get("/hello", context -> context.text("hi"))
                .start()) {
            var client = HttpClient.newHttpClient();
            for (String path : List.of("/hello", "/missing")) {
                HttpResponse<String> response = client.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.localPort() + path)).build(),
                        HttpResponse.BodyHandlers.ofString());

                DEFAULTS.forEach((name, value) -> assertEquals(
                        List.of(value), response.headers().allValues(name), path + " " + name));
            }
        }
    }

    private static void assertDefaults(VoltTest.Response response, int status) {
        assertEquals(status, response.status());
        assertDefaults(response);
    }

    private static void assertDefaults(VoltTest.Response response) {
        DEFAULTS.forEach((name, value) -> assertEquals(
                List.of(value), response.headerAll(name), () -> response.status() + " " + name));
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
