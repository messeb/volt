package net.messeb.volt;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestIdTest {
    @Test
    void generatesAnIdExposesItOnTheContextAndSendsItBack() {
        try (var app = app().requestIds().get("/id", context -> context.text(context.requestId()))) {
            var response = VoltTest.request(app).get("/id");

            assertEquals(200, response.status());
            String id = response.header("X-Request-Id");
            assertNotNull(id);
            assertEquals(id, response.bodyString());
            assertEquals(id, UUID.fromString(id).toString());
        }
    }

    @Test
    void generatesADifferentIdForEveryRequest() {
        try (var app = app().requestIds().get("/", context -> context.text("ok"))) {
            String first = VoltTest.request(app).get("/").header("X-Request-Id");
            String second = VoltTest.request(app).get("/").header("X-Request-Id");

            assertNotEquals(first, second);
        }
    }

    @Test
    void keepsASafeIncomingIdSoAProxysIdCarriesThrough() {
        String incoming = "edge-01:7f3a.9b_c+d/e=f@g";
        try (var app = app().requestIds().get("/id", context -> context.text(context.requestId()))) {
            var response = VoltTest.request(app).header("X-Request-Id", incoming).get("/id");

            assertEquals(incoming, response.header("X-Request-Id"));
            assertEquals(incoming, response.bodyString());
        }
    }

    @Test
    void replacesUnsafeIncomingIdsInsteadOfEchoingThem() {
        String[] hostile = {
                "",
                "a b",
                "id\tvalue",
                "<script>",
                "id;evil=1",
                "id,other",
                "café",
                "x".repeat(RequestIds.MAX_LENGTH + 1),
        };
        try (var app = app().requestIds().get("/id", context -> context.text(context.requestId()))) {
            for (String value : hostile) {
                var response = VoltTest.request(app).header("X-Request-Id", value).get("/id");

                String id = response.header("X-Request-Id");
                assertNotEquals(value, id, () -> "echoed unsafe id: " + value);
                assertEquals(id, UUID.fromString(id).toString());
            }
        }
    }

    @Test
    void acceptsAnIdAtTheLengthLimit() {
        String longest = "x".repeat(RequestIds.MAX_LENGTH);
        try (var app = app().requestIds().get("/", context -> context.text("ok"))) {
            var response = VoltTest.request(app).header("X-Request-Id", longest).get("/");

            assertEquals(longest, response.header("X-Request-Id"));
        }
    }

    @Test
    void replacesRepeatedIncomingIds() {
        try (var app = app().requestIds().get("/", context -> context.text("ok"))) {
            var response = VoltTest.request(app)
                    .addHeader("X-Request-Id", "first")
                    .addHeader("X-Request-Id", "second")
                    .get("/");

            String id = response.header("X-Request-Id");
            assertEquals(1, response.headerAll("X-Request-Id").size());
            assertEquals(id, UUID.fromString(id).toString());
        }
    }

    @Test
    void sendsTheIdOnErrorResponsesToo() {
        try (var app = app()
                .requestIds()
                .maxRequestHeaders(3, 10_000)
                .apiKey("X-Api-Key", "key"::equals)
                .get("/boom", context -> {
                    throw new IllegalStateException("internal detail");
                })
                .get("/teapot", context -> {
                    throw new HttpException(418, "short and stout");
                })) {
            var request = VoltTest.request(app).header("X-Api-Key", "key");
            assertIdSent(request.header("X-Request-Id", "e-404").get("/missing"), 404, "e-404");
            assertIdSent(request.header("X-Request-Id", "e-405").post("/boom"), 405, "e-405");
            assertIdSent(request.header("X-Request-Id", "e-500").get("/boom"), 500, "e-500");
            assertIdSent(request.header("X-Request-Id", "e-418").get("/teapot"), 418, "e-418");
            assertIdSent(VoltTest.request(app).header("X-Request-Id", "e-401").get("/boom"), 401, "e-401");
            assertIdSent(VoltTest.request(app)
                    .header("X-Request-Id", "e-431")
                    .header("A", "1")
                    .header("B", "2")
                    .header("C", "3")
                    .get("/boom"), 431, "e-431");
        }
    }

    @Test
    void overridesAHandlerThatSetsTheSameHeader() {
        try (var app = app()
                .requestIds()
                .get("/", context -> context.header("X-Request-Id", "forged").text("ok"))) {
            var response = VoltTest.request(app).header("X-Request-Id", "real").get("/");

            assertEquals(List.of("real"), response.headerAll("X-Request-Id"));
        }
    }

    @Test
    void usesACustomHeaderName() {
        try (var app = app()
                .requestIds("X-Correlation-Id")
                .get("/id", context -> context.text(context.requestId()))) {
            var response = VoltTest.request(app)
                    .header("X-Correlation-Id", "corr-1")
                    .header("X-Request-Id", "ignored")
                    .get("/id");

            assertEquals("corr-1", response.bodyString());
            assertEquals("corr-1", response.header("X-Correlation-Id"));
            assertNull(response.header("X-Request-Id"));
        }
    }

    @Test
    void isOffByDefault() {
        try (var app = app().get("/id", context -> context.text(String.valueOf(context.requestId())))) {
            var response = VoltTest.request(app).header("X-Request-Id", "abc").get("/id");

            assertEquals("null", response.bodyString());
            assertNull(response.header("X-Request-Id"));
        }
    }

    @Test
    void defaultRequestLogLineEndsWithTheId() {
        Logger logger = Logger.getLogger(RequestLog.class.getName());
        var records = new CopyOnWriteArrayList<LogRecord>();
        Handler capture = capture(records::add);
        Level previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addHandler(capture);
        try (var app = app().requestIds().requestLog().get("/health", context -> context.text("ok"))) {
            VoltTest.request(app).header("X-Request-Id", "req-7").get("/health");

            assertEquals(1, records.size());
            String line = records.getFirst().getMessage();
            assertTrue(line.matches("GET /health 200 \\d+ ms id=req-7"), line);
        } finally {
            logger.removeHandler(capture);
            logger.setLevel(previousLevel);
        }
    }

    @Test
    void customRequestLogSinksStillReceiveEntries() {
        var entries = new CopyOnWriteArrayList<RequestLog>();
        try (var app = app().requestIds().requestLog(entries::add).get("/", context -> context.text("ok"))) {
            VoltTest.request(app).get("/");

            assertEquals(1, entries.size());
            assertEquals(200, entries.getFirst().status());
        }
    }

    @Test
    void validatesTheHeaderNameAndRefusesChangesAfterStart() {
        try (var app = app()) {
            assertThrows(IllegalArgumentException.class, () -> app.requestIds(null));
            assertThrows(IllegalArgumentException.class, () -> app.requestIds(" "));
            assertThrows(IllegalArgumentException.class, () -> app.requestIds("X-Id\r\nSet-Cookie"));
            assertThrows(IllegalArgumentException.class, () -> app.requestIds("X Id"));
            app.start();
            assertThrows(IllegalStateException.class, app::requestIds);
            assertThrows(IllegalStateException.class, () -> app.requestIds("X-Trace"));
        }
    }

    @Test
    void worksOverARealSocketAndInTheLog() throws Exception {
        Logger logger = Logger.getLogger(RequestLog.class.getName());
        var lines = new LinkedBlockingQueue<String>();
        Handler capture = capture(record -> lines.add(record.getMessage()));
        Level previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addHandler(capture);
        try (var app = app()
                .requestIds()
                .requestLog()
                .get("/hello", context -> context.text("hi " + context.requestId()))
                .start()) {
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.localPort() + "/hello"))
                            .header("X-Request-Id", "sock-1")
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());
            assertEquals("hi sock-1", response.body());
            assertEquals("sock-1", response.headers().firstValue("X-Request-Id").orElseThrow());
            // Over a socket the client can see the response before the line is logged.
            String line = lines.poll(5, TimeUnit.SECONDS);
            assertNotNull(line, "no request log line within 5 seconds");
            assertTrue(line.endsWith(" id=sock-1"), line);
        } finally {
            logger.removeHandler(capture);
            logger.setLevel(previousLevel);
        }
    }

    private static void assertIdSent(VoltTest.Response response, int status, String id) {
        assertEquals(status, response.status());
        assertEquals(id, response.header("X-Request-Id"), () -> "status " + status);
    }

    private static Handler capture(java.util.function.Consumer<LogRecord> target) {
        return new Handler() {
            @Override
            public void publish(LogRecord record) {
                target.accept(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
