package net.messeb.volt;

import org.junit.jupiter.api.Test;

import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TrailingSlashTest {

    @Test
    void strictIsTheDefault() {
        try (var app = app().get("/users", context -> context.text("list"))) {
            assertEquals(200, VoltTest.request(app).get("/users").status());
            assertEquals(404, VoltTest.request(app).get("/users/").status());
        }
    }

    @Test
    void redirectAnswers308WithTheQueryKept() {
        try (var app = app().trailingSlash(TrailingSlash.REDIRECT)
                .get("/users", context -> context.text("list"))
                .post("/users", context -> context.text("created"))) {
            var get = VoltTest.request(app).get("/users/?page=2&sort=name");
            assertEquals(308, get.status());
            assertEquals("/users?page=2&sort=name", get.header("Location"));
            assertEquals(0, get.bodyBytes().length);

            var post = VoltTest.request(app).body("x").post("/users/");
            assertEquals(308, post.status());
            assertEquals("/users", post.header("Location"));

            assertEquals("list", VoltTest.request(app).get("/users").bodyString());
        }
    }

    @Test
    void redirectKeepsThePathAsSentWithoutDecodingIt() {
        try (var app = app().trailingSlash(TrailingSlash.REDIRECT)
                .get("/files/{name}", context -> context.text(context.path("name")))) {
            var response = VoltTest.request(app).get("/files/a%20b%0D%0AX-Injected:%201/");
            assertEquals(308, response.status());
            assertEquals("/files/a%20b%0D%0AX-Injected:%201", response.header("Location"));
            assertNull(response.header("X-Injected"));
        }
    }

    @Test
    void ignoreRoutesTheSlashedPathAsTheCanonicalOne() {
        try (var app = app().trailingSlash(TrailingSlash.IGNORE)
                .get("/users", context -> context.text("list"))
                .get("/users/{id}", context -> context.text("user " + context.path("id")))) {
            assertEquals("list", VoltTest.request(app).get("/users/").bodyString());
            assertEquals("user 7", VoltTest.request(app).get("/users/7/").bodyString());
            assertEquals("user 7", VoltTest.request(app).get("/users/7").bodyString());
        }
    }

    @Test
    void parameterNoLongerSwallowsTheEmptySegmentAfterASlash() {
        // In STRICT mode /users/ matches /users/{id} with an empty id (unchanged behaviour).
        try (var strict = app()
                .get("/users", context -> context.text("list"))
                .get("/users/{id}", context -> context.text("id=[" + context.path("id") + "]"))) {
            assertEquals("id=[]", VoltTest.request(strict).get("/users/").bodyString());
        }
        try (var redirect = app().trailingSlash(TrailingSlash.REDIRECT)
                .get("/users", context -> context.text("list"))
                .get("/users/{id}", context -> context.text("id=[" + context.path("id") + "]"))) {
            var response = VoltTest.request(redirect).get("/users/");
            assertEquals(308, response.status());
            assertEquals("/users", response.header("Location"));
        }
        // Without a canonical route the old match stays, so nothing else changes.
        try (var ignore = app().trailingSlash(TrailingSlash.IGNORE)
                .get("/users/{id}", context -> context.text("id=[" + context.path("id") + "]"))) {
            assertEquals("id=[]", VoltTest.request(ignore).get("/users/").bodyString());
        }
    }

    @Test
    void aRouteThatMatchesAsIsWins() throws Exception {
        Path directory = Files.createTempDirectory("volt-slash");
        Files.writeString(directory.resolve("index.html"), "<p>index</p>");
        try (var app = app().trailingSlash(TrailingSlash.REDIRECT)
                .staticFiles("/assets", directory)
                .get("/docs/", context -> context.text("slashed"))
                .get("/docs", context -> context.text("plain"))) {
            assertEquals(200, VoltTest.request(app).get("/assets/").status());
            assertEquals("slashed", VoltTest.request(app).get("/docs/").bodyString());
        }
    }

    @Test
    void onlyOneSlashIsRemovedAndUnknownPathsStay404() {
        for (TrailingSlash mode : new TrailingSlash[] {TrailingSlash.REDIRECT, TrailingSlash.IGNORE}) {
            try (var app = app().trailingSlash(mode)
                    .get("/", context -> context.text("root"))
                    .get("/users", context -> context.text("list"))) {
                assertEquals(404, VoltTest.request(app).get("/users//").status(), mode.name());
                assertEquals(404, VoltTest.request(app).get("/missing/").status(), mode.name());
                assertEquals("root", VoltTest.request(app).get("/").bodyString(), mode.name());
            }
        }
    }

    @Test
    void neverBuildsAProtocolRelativeTarget() {
        assertNull(PathPattern.RequestPath.parse("//evil.example/").withoutTrailingSlash());
        assertNull(PathPattern.RequestPath.parse("/\\evil.example/").withoutTrailingSlash());
        assertNull(PathPattern.RequestPath.parse("/users//").withoutTrailingSlash());
        assertNull(PathPattern.RequestPath.parse("/").withoutTrailingSlash());
        assertEquals("/users", PathPattern.RequestPath.parse("/users/").withoutTrailingSlash().value());
    }

    @Test
    void neverRedirectsToAnotherHostOverARealSocket() throws Exception {
        try (var app = app().trailingSlash(TrailingSlash.REDIRECT)
                .get("/{a}", context -> context.text("one"))
                .get("/{a}/{b}", context -> context.text("two"))
                .start()) {
            for (String target : new String[] {
                    "//evil.example/", "///evil.example/", "/%2F%2Fevil.example/", "/%5Cevil.example/"}) {
                String head = rawRequest(app.localPort(), target);
                for (String line : head.split("\r\n")) {
                    if (line.regionMatches(true, 0, "Location:", 0, 9)) {
                        String location = line.substring(9).trim();
                        assertFalse(location.startsWith("//") || location.startsWith("/\\"),
                                target + " -> " + location);
                    }
                }
            }
        }
    }

    private static String rawRequest(int port, String target) throws Exception {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5_000);
            socket.getOutputStream().write(("GET " + target + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    @Test
    void ignoreRunsPathScopedFiltersForTheSlashedPath() {
        var seen = new ArrayList<String>();
        try (var app = app().trailingSlash(TrailingSlash.IGNORE)
                .before("/admin", context -> {
                    if (context.header("X-Admin") == null) {
                        context.status(403).text("forbidden");
                    }
                })
                .after("/admin", context -> seen.add("after " + context.requestPath()))
                .get("/admin", context -> context.text("secret"))) {
            var response = VoltTest.request(app).get("/admin/");
            assertEquals(403, response.status());
            assertEquals("forbidden", response.bodyString());
            assertEquals("secret", VoltTest.request(app).header("X-Admin", "1").get("/admin/").bodyString());
            assertEquals(List.of("after /admin/", "after /admin/"), seen);
        }
    }

    @Test
    void redirectRunsNoHandlerForTheSlashedPath() {
        var calls = new ArrayList<String>();
        try (var app = app().trailingSlash(TrailingSlash.REDIRECT)
                .apiKey(key -> key.equals("k"))
                .get("/admin", context -> calls.add("handler"))) {
            var response = VoltTest.request(app).get("/admin/");
            assertEquals(308, response.status());
            assertEquals(List.of(), calls);
            assertEquals(401, VoltTest.request(app).get("/admin").status());
        }
    }

    @Test
    void corsHeadersReachTheRedirectAndPreflightsAreAnswered() {
        try (var app = app().trailingSlash(TrailingSlash.REDIRECT)
                .cors(Cors.allowOrigin("https://app.example"))
                .get("/users", context -> context.text("list"))) {
            var redirect = VoltTest.request(app).header("Origin", "https://app.example").get("/users/");
            assertEquals(308, redirect.status());
            assertEquals("https://app.example", redirect.header("Access-Control-Allow-Origin"));

            var preflight = VoltTest.request(app)
                    .header("Origin", "https://app.example")
                    .header("Access-Control-Request-Method", "GET")
                    .options("/users/");
            assertEquals(204, preflight.status());
        }
    }

    @Test
    void methodNotAllowedStillAppliesToTheCanonicalPath() {
        try (var app = app().trailingSlash(TrailingSlash.IGNORE).get("/users", context -> context.text("list"))) {
            var response = VoltTest.request(app).delete("/users/");
            assertEquals(405, response.status());
        }
    }

    @Test
    void configurationRules() {
        assertThrows(NullPointerException.class, () -> app().trailingSlash(null));
        try (var app = app().get("/users", context -> context.text("list")).start()) {
            assertThrows(IllegalStateException.class, () -> app.trailingSlash(TrailingSlash.IGNORE));
        }
        try (var app = app().trailingSlash(TrailingSlash.IGNORE).trailingSlash(TrailingSlash.STRICT)
                .get("/users", context -> context.text("list"))) {
            assertEquals(404, VoltTest.request(app).get("/users/").status());
        }
    }

    @Test
    void redirectsOverARealSocket() throws Exception {
        try (var app = app().trailingSlash(TrailingSlash.REDIRECT)
                .get("/users", context -> context.json(Map.of("page", context.query("page", "1"))))
                .start()) {
            var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + app.localPort() + "/users/?page=3")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            assertEquals("{\"page\":\"3\"}", response.body());
            assertEquals("/users", response.uri().getPath());
            assertEquals(308, response.previousResponse().orElseThrow().statusCode());
        }
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
