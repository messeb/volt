package net.messeb.volt;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TypedParametersTest {

    @Test
    void readsIntAndLongPathParameters() {
        try (var app = app()
                .get("/users/{id}", context -> context.json(context.pathInt("id") + 1))
                .get("/orders/{id}", context -> context.json(context.pathLong("id")))) {
            assertEquals("43", VoltTest.request(app).get("/users/42").bodyString());
            assertEquals("-6", VoltTest.request(app).get("/users/-7").bodyString());
            assertEquals("8", VoltTest.request(app).get("/users/+7").bodyString());
            assertEquals("9007199254740993", VoltTest.request(app).get("/orders/9007199254740993").bodyString());
            assertEquals(String.valueOf(Long.MIN_VALUE),
                    VoltTest.request(app).get("/orders/" + Long.MIN_VALUE).bodyString());
        }
    }

    @Test
    void answers400ForMalformedPathParameters() {
        try (var app = app().get("/users/{id}", context -> context.json(context.pathInt("id")))) {
            for (String id : new String[] {"abc", "12a", "1.5", "-", "+", "0x10", "1e3", "%20" + "1", "1%20"}) {
                var response = VoltTest.request(app).get("/users/" + id);
                assertEquals(400, response.status(), id);
                assertTrue(response.bodyString().contains("invalid integer path parameter: id"), id);
            }
        }
    }

    @Test
    void answers400ForOutOfRangeValuesInsteadOfWrapping() {
        try (var app = app()
                .get("/users/{id}", context -> context.json(context.pathInt("id")))
                .get("/orders/{id}", context -> context.json(context.pathLong("id")))) {
            assertEquals(200, VoltTest.request(app).get("/users/2147483647").status());
            assertEquals(200, VoltTest.request(app).get("/users/-2147483648").status());
            assertEquals(400, VoltTest.request(app).get("/users/2147483648").status());
            assertEquals(400, VoltTest.request(app).get("/users/-2147483649").status());
            assertEquals(400, VoltTest.request(app).get("/orders/9223372036854775808").status());
            assertEquals(400, VoltTest.request(app).get("/orders/99999999999999999999999999").status());
        }
    }

    @Test
    void refusesNonAsciiDigitsThatJavaWouldOtherwiseParse() {
        // Integer.parseInt accepts these, so two URLs would name one resource.
        assertEquals(12, Integer.parseInt("١٢"));
        try (var app = app()
                .get("/users/{id}", context -> context.json(context.pathInt("id")))
                .get("/list", context -> context.json(context.queryInt("page", 1)))) {
            assertEquals(400, VoltTest.request(app).get("/users/%D9%A1%D9%A2").status());
            assertEquals(400, VoltTest.request(app).get("/users/%EF%BC%91").status());
            assertEquals(400, VoltTest.request(app).get("/list?page=%D9%A1").status());
        }
    }

    @Test
    void neverEchoesTheRequestValue() {
        try (var app = app().get("/users/{id}", context -> context.json(context.pathInt("id")))) {
            var response = VoltTest.request(app).get("/users/%3Cscript%3Esecret");

            assertEquals(400, response.status());
            assertFalse(response.bodyString().contains("script"));
            assertFalse(response.bodyString().contains("secret"));
        }
    }

    @Test
    void missingPathParameterIsA400() {
        try (var app = app().get("/users", context -> context.json(context.pathInt("id")))) {
            var response = VoltTest.request(app).get("/users");

            assertEquals(400, response.status());
            assertTrue(response.bodyString().contains("missing path parameter: id"));
        }
    }

    @Test
    void blankNameIsAProgrammingError() {
        var failures = new java.util.ArrayList<String>();
        try (var app = app().get("/users/{id}", context -> {
            for (Runnable call : new Runnable[] {
                    () -> context.pathInt(" "), () -> context.pathLong(null), () -> context.queryLong("", 1)}) {
                try {
                    call.run();
                    failures.add("none");
                } catch (RuntimeException exception) {
                    failures.add(exception.getClass().getSimpleName());
                }
            }
            context.empty();
        })) {
            assertEquals(200, VoltTest.request(app).get("/users/1").status());
            assertEquals(java.util.List.of("IllegalArgumentException", "IllegalArgumentException",
                    "IllegalArgumentException"), failures);
        }
    }

    @Test
    void queryLongUsesTheFallbackAndTheSameRules() {
        try (var app = app().get("/list", context -> context.json(context.queryLong("after", -1L)))) {
            assertEquals("-1", VoltTest.request(app).get("/list").bodyString());
            assertEquals("5000000000", VoltTest.request(app).get("/list?after=5000000000").bodyString());
            var response = VoltTest.request(app).get("/list?after=5x");
            assertEquals(400, response.status());
            assertTrue(response.bodyString().contains("invalid integer query parameter: after"));
            assertEquals(400, VoltTest.request(app).get("/list?after=").status());
            assertEquals(400, VoltTest.request(app).get("/list?after=9223372036854775808").status());
        }
    }

    @Test
    void queryIntKeepsItsBehaviourForAsciiInput() {
        try (var app = app().get("/list", context -> context.json(context.queryInt("page", 1)))) {
            assertEquals("1", VoltTest.request(app).get("/list").bodyString());
            assertEquals("-3", VoltTest.request(app).get("/list?page=-3").bodyString());
            assertEquals("3", VoltTest.request(app).get("/list?page=%2B3").bodyString());
            assertEquals(400, VoltTest.request(app).get("/list?page=2147483648").status());
            assertEquals(400, VoltTest.request(app).get("/list?page=x").status());
        }
    }

    @Test
    void worksOverARealSocket() throws Exception {
        try (var app = app().get("/users/{id}", context -> context.json(context.pathLong("id"))).start()) {
            var client = HttpClient.newHttpClient();
            HttpResponse<String> ok = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.localPort() + "/users/123")).build(),
                    HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> bad = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.localPort() + "/users/abc")).build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(200, ok.statusCode());
            assertEquals("123", ok.body());
            assertEquals(400, bad.statusCode());
            assertTrue(bad.body().contains("invalid integer path parameter: id"));
        }
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
