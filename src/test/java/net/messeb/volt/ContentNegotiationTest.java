package net.messeb.volt;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentNegotiationTest {
    private static final String JSON = "application/json";
    private static final String HTML = "text/html";

    @Test
    void answersJsonOrHtmlFromOneRoute() {
        try (var app = app().get("/report", context -> {
            String type = context.accepts(JSON, HTML);
            if (type == null) {
                throw new NotAcceptable();
            }
            if (type.equals(HTML)) {
                context.html("<p>ok</p>");
            } else {
                context.json(Map.of("ok", true));
            }
        })) {
            var browser = VoltTest.request(app)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .get("/report");
            assertEquals(200, browser.status());
            assertEquals("text/html; charset=utf-8", browser.header("Content-Type"));
            assertEquals("Accept", browser.header("Vary"));

            var api = VoltTest.request(app).header("Accept", "application/json").get("/report");
            assertEquals("application/json; charset=utf-8", api.header("Content-Type"));
            assertEquals("{\"ok\":true}", api.bodyString());
            assertEquals("Accept", api.header("Vary"));

            var curl = VoltTest.request(app).header("Accept", "*/*").get("/report");
            assertEquals("application/json; charset=utf-8", curl.header("Content-Type"));

            var none = VoltTest.request(app).get("/report");
            assertEquals("application/json; charset=utf-8", none.header("Content-Type"));
            assertEquals("Accept", none.header("Vary"));
        }
    }

    @Test
    void refusesWith406AndVaryWhenNothingIsAcceptable() {
        try (var app = app().get("/report", context -> {
            if (context.accepts(JSON) == null) {
                throw new NotAcceptable();
            }
            context.json(Map.of("ok", true));
        })) {
            var response = VoltTest.request(app).header("Accept", "image/png").get("/report");
            assertEquals(406, response.status());
            assertEquals("Accept", response.header("Vary"));
            assertEquals("{\"error\":\"not acceptable\"}", response.bodyString());
            assertFalse(response.bodyString().contains("image/png"));
        }
    }

    @Test
    void followsWeightsSpecificityAndOrder() {
        // Highest weight wins; q=0 refuses.
        assertEquals(HTML, pick("application/json;q=0.5, text/html", JSON, HTML));
        assertEquals(HTML, pick("application/json;q=0, */*", JSON, HTML));
        assertNull(pick("application/json;q=0", JSON));
        assertNull(pick("*/*;q=0", JSON, HTML));
        // The most specific matching range sets the weight, whatever its position.
        assertEquals(HTML, pick("*/*;q=0.1, application/*;q=0.2, text/html;q=0.3", JSON, HTML));
        assertNull(pick("text/*, text/html;q=0", HTML));
        assertEquals("text/plain", pick("text/*, text/html;q=0", HTML, "text/plain"));
        assertEquals(JSON, pick("application/*;q=0, application/json", JSON));
        // Equal weights: the more specific range, then the earlier range, then the offer order.
        assertEquals(HTML, pick("text/html, */*", JSON, HTML));
        assertEquals(HTML, pick("text/html, application/json", JSON, HTML));
        assertEquals(JSON, pick("application/json, text/html", HTML, JSON));
        assertEquals(JSON, pick("*/*", JSON, HTML));
        assertEquals(HTML, pick("*/*", HTML, JSON));
        // The same offer twice: the first is returned.
        assertEquals(JSON, pick("application/json", JSON, JSON));
    }

    @Test
    void comparesCaseInsensitivelyAndReturnsTheOfferAsPassed() {
        assertEquals("Application/JSON", pick("APPLICATION/json", "Application/JSON"));
        assertEquals(HTML, pick("TEXT/*;Q=0.5", HTML));
        assertEquals("application/vnd.api+json",
                pick("application/vnd.api+json, application/json;q=0.5", JSON, "application/vnd.api+json"));
    }

    @Test
    void combinesRepeatedFieldsAndIgnoresEmptyMembers() {
        try (var app = app().get("/", context -> context.text(String.valueOf(context.accepts(JSON, HTML))))) {
            var response = VoltTest.request(app)
                    .addHeader("Accept", "application/json;q=0.1")
                    .addHeader("Accept", " ,, text/html , ")
                    .get("/");
            assertEquals(HTML, response.bodyString());
        }
    }

    @Test
    void skipsInvalidMembersAndNeverThrowsOnHostileInput() {
        assertEquals(HTML, pick("garbage, text/html", JSON, HTML));
        assertEquals(HTML, pick("application/json;q=2, text/html;q=0.1", JSON, HTML));
        for (String field : List.of("", "garbage", "json", "application", "application/", "/json",
                "*/json", "application/json;q=", "application/json;q=1.5", "application/json;q=0.1234",
                "application/json;q=.5", "application/json;q=\"1\"", "application/json;=1",
                "application/json garbage", "application/json;charset", "applicätion/json",
                "application/json;charset=\"utf-8", "\"application/json\"")) {
            assertNull(pick(field, JSON), field);
        }
        // A huge field is parsed in linear time and still finds the one valid member.
        String hostile = "x/y;a=\"\\\",\" ;".repeat(4000) + ", application/json";
        assertEquals(JSON, pick(hostile, JSON));
        assertNull(pick(",".repeat(60_000), JSON));
        // Characters a socket could carry but VoltTest refuses: controls and non-Latin-1.
        List<String[]> json = List.<String[]>of(new String[] {"application", "json"});
        for (String field : List.of("application/js\u0000on", "application/json;a=\"\u0001\"",
                "application/json;a=\"\u20ac\"", "application/json;a=\"x\\")) {
            assertEquals(-1, ContentNegotiation.preferred(List.of(field), json), field);
        }
        assertEquals(0, ContentNegotiation.preferred(null, json));
        assertEquals(0, ContentNegotiation.preferred(List.of(), json));
    }

    @Test
    void rangesWithParametersOnlyMatchTheSameParameters() {
        assertNull(pick("text/html;level=1", HTML));
        assertEquals(HTML, pick("text/html;level=1, text/html;q=0.5", HTML));
        assertNull(pick("application/json; charset=\"utf-8\"", JSON));
        // Parameters after q are accept extensions and do not narrow the range.
        assertEquals(JSON, pick("application/json;q=0.5;ext=1;flag", JSON));
        assertEquals(JSON, pick("application/json; q=0.5 ; ext=\"a,b\"", JSON));
    }

    @Test
    void addsVaryOnceAndKeepsExistingVaryValues() {
        try (var app = app().get("/", context -> {
            context.addHeader("Vary", "Origin");
            context.accepts(JSON);
            context.accepts(JSON, HTML);
            context.text("ok");
        }).get("/star", context -> {
            context.header("Vary", "*");
            context.accepts(JSON);
            context.text("ok");
        }).get("/lower", context -> {
            context.header("Vary", "accept");
            context.accepts(JSON);
            context.text("ok");
        })) {
            assertEquals(List.of("Origin", "Accept"), VoltTest.request(app).get("/").headerAll("Vary"));
            assertEquals(List.of("*"), VoltTest.request(app).get("/star").headerAll("Vary"));
            assertEquals(List.of("accept"), VoltTest.request(app).get("/lower").headerAll("Vary"));
        }
    }

    @Test
    void worksWithCompressionVary() {
        String large = "volt ".repeat(400);
        try (var app = app().compression().get("/", context -> {
            context.accepts("text/plain");
            context.text(large);
        })) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/");
            assertEquals("gzip", response.header("Content-Encoding"));
            assertEquals(List.of("Accept", "Accept-Encoding"), response.headerAll("Vary"));
        }
    }

    @Test
    void rejectsInvalidOffers() {
        var failure = new AtomicReference<Throwable>();
        try (var app = app().get("/", context -> {
            for (Runnable call : List.<Runnable>of(
                    () -> context.accepts(),
                    () -> context.accepts("json"),
                    () -> context.accepts("*/*"),
                    () -> context.accepts("text/*"),
                    () -> context.accepts("*/json"),
                    () -> context.accepts("text/html; charset=utf-8"),
                    () -> context.accepts(" text/html"),
                    () -> context.accepts("text/html "),
                    () -> context.accepts("text/"),
                    () -> context.accepts("/html"),
                    () -> context.accepts("text/html/x"),
                    () -> context.accepts(JSON, ""))) {
                try {
                    call.run();
                    failure.set(new AssertionError("accepted an invalid offer"));
                } catch (IllegalArgumentException expected) {
                    // expected
                }
            }
            assertThrows(NullPointerException.class, () -> context.accepts((String[]) null));
            assertThrows(NullPointerException.class, () -> context.accepts(JSON, null));
            context.text("ok");
        })) {
            assertEquals(200, VoltTest.request(app).get("/").status());
            assertNull(failure.get());
        }
    }

    @Test
    void notAcceptableIsA406WithVary() {
        var exception = new NotAcceptable();
        assertEquals(406, exception.status());
        assertEquals("not acceptable", exception.getMessage());
        assertEquals(Map.of("Vary", "Accept"), exception.headers());
        assertTrue(exception instanceof HttpException);
    }

    @Test
    void negotiatesOverARealSocket() throws Exception {
        try (var app = app().get("/report", context -> {
            String type = context.accepts(JSON, HTML);
            if (type == null) {
                throw new NotAcceptable();
            }
            context.text(type);
        }).start()) {
            var client = HttpClient.newHttpClient();
            URI uri = URI.create("http://127.0.0.1:" + app.localPort() + "/report");
            HttpResponse<String> html = client.send(HttpRequest.newBuilder(uri)
                    .header("Accept", "text/html;q=0.9, application/json;q=0.1").build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, html.statusCode());
            assertEquals(HTML, html.body());
            assertEquals("Accept", html.headers().firstValue("Vary").orElseThrow());

            HttpResponse<String> refused = client.send(HttpRequest.newBuilder(uri)
                    .header("Accept", "image/png").build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(406, refused.statusCode());
            assertEquals("Accept", refused.headers().firstValue("Vary").orElseThrow());
        }
    }

    private static String pick(String accept, String... offers) {
        try (var app = app().get("/", context -> context.text(String.valueOf(context.accepts(offers))))) {
            String body = VoltTest.request(app).header("Accept", accept).get("/").bodyString();
            return body.equals("null") ? null : body;
        }
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
