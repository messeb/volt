package net.messeb.volt;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestLogTest {
    @Test
    void recordsMethodRawPathStatusAndDuration() {
        var entries = new CopyOnWriteArrayList<RequestLog>();
        try (var app = app()
                .requestLog(entries::add)
                .post("/users/{id}", context -> context.status(201).text("created"))) {

            VoltTest.request(app).body("Ada").post("/users/42");

            RequestLog entry = single(entries);
            assertEquals("POST", entry.method());
            assertEquals("/users/42", entry.path());
            assertEquals(201, entry.status());
            assertFalse(entry.duration().isNegative());
            assertTrue(entry.toString().matches("POST /users/42 201 \\d+ ms"), entry.toString());
        }
    }

    @Test
    void leavesOutQueryStringsBecauseTheyCanCarryCredentials() {
        var entries = new CopyOnWriteArrayList<RequestLog>();
        try (var app = app()
                .requestLog(entries::add)
                .get("/download", context -> context.text("file"),
                        Auth.query("api_key", "s3cret"::equals))) {

            var response = VoltTest.request(app).get("/download?api_key=s3cret&name=report");

            assertEquals(200, response.status());
            RequestLog entry = single(entries);
            assertEquals("/download", entry.path());
            assertFalse(entry.toString().contains("s3cret"));
            assertFalse(entry.toString().contains("?"));
        }
    }

    @Test
    void recordsTheStatusOfRoutingErrorsMappedErrorsAndShortCircuits() {
        var entries = new CopyOnWriteArrayList<RequestLog>();
        try (var app = app()
                .requestLog(entries::add)
                .apiKey("X-Api-Key", "key"::equals)
                .get("/health", context -> context.text("ok"), Auth.none())
                .get("/private", context -> context.text("secret"))
                .get("/bad", context -> {
                    throw new BadRequest("bad input");
                }, Auth.none())
                .get("/boom", context -> {
                    throw new IllegalStateException("boom");
                }, Auth.none())) {

            var client = VoltTest.request(app);
            client.get("/health");
            client.get("/missing");
            client.post("/health");
            client.get("/private");
            client.get("/bad");
            client.get("/boom");

            assertEquals(
                    List.of(200, 404, 405, 401, 400, 500),
                    entries.stream().map(RequestLog::status).toList());
        }
    }

    @Test
    void recordsRequestsRejectedBeforeMiddlewareRuns() {
        var entries = new CopyOnWriteArrayList<RequestLog>();
        try (var app = app()
                .maxRequestHeaders(2, 1_000)
                .requestLog(entries::add)
                .get("/", context -> context.text("ok"))) {

            var response = VoltTest.request(app)
                    .header("X-One", "1")
                    .header("X-Two", "2")
                    .header("X-Three", "3")
                    .get("/");

            assertEquals(431, response.status());
            assertEquals(431, single(entries).status());
        }
    }

    @Test
    void keepsPathsPercentEncodedSoTheyCannotBreakLogLines() {
        var entries = new CopyOnWriteArrayList<RequestLog>();
        try (var app = app()
                .requestLog(entries::add)
                .get("/files/*", context -> context.text("file"))) {

            VoltTest.request(app).get("/files/a%0D%0Aforged%20entry");

            String line = single(entries).toString();
            assertTrue(line.contains("/files/a%0D%0Aforged%20entry"), line);
            assertFalse(line.contains("\n") || line.contains("\r"));
        }
    }

    @Test
    void shortensVeryLongPaths() {
        String longPath = "/" + "a".repeat(2_000);
        var entry = new RequestLog("GET", longPath, 200, Duration.ZERO);

        assertEquals(RequestLog.MAX_PATH_LENGTH, entry.path().length());
        assertTrue(entry.path().endsWith("..."));
        assertTrue(entry.path().startsWith("/aaa"));
    }

    @Test
    void aFailingSinkDoesNotAffectTheResponse() {
        try (var app = app()
                .requestLog(entry -> {
                    throw new IllegalStateException("sink down");
                })
                .get("/", context -> context.text("ok"))) {

            var response = VoltTest.request(app).get("/");

            assertEquals(200, response.status());
            assertEquals("ok", response.bodyString());
        }
    }

    @Test
    void defaultLogWritesOneInfoLinePerRequestToTheSystemLogger() {
        Logger logger = Logger.getLogger(RequestLog.class.getName());
        var records = new CopyOnWriteArrayList<LogRecord>();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Level previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addHandler(capture);
        try (var app = app().requestLog().get("/health", context -> context.text("ok"))) {
            VoltTest.request(app).get("/health?verbose=true");

            LogRecord record = single(records);
            assertEquals(Level.INFO, record.getLevel());
            assertTrue(record.getMessage().matches("GET /health 200 \\d+ ms"), record.getMessage());
        } finally {
            logger.removeHandler(capture);
            logger.setLevel(previousLevel);
        }
    }

    @Test
    void recordsRequestsServedOverTheNetwork() throws Exception {
        var entries = new LinkedBlockingQueue<RequestLog>();
        try (var app = app()
                .requestLog(entries::add)
                .get("/hello/{name}", context -> context.text("hi " + context.path("name")))
                .start()) {

            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + app.localPort() + "/hello/Ada?token=hidden")).build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());
            // Over a socket the client can see the response before the entry is recorded.
            RequestLog entry = entries.poll(5, TimeUnit.SECONDS);
            assertNotNull(entry, "no request log entry within 5 seconds");
            assertEquals("GET", entry.method());
            assertEquals("/hello/Ada", entry.path());
            assertEquals(200, entry.status());
        }
    }

    @Test
    void mustBeConfiguredBeforeStartAndRejectsNull() {
        try (var app = app()) {
            assertThrows(NullPointerException.class, () -> app.requestLog(null));
            app.start();
            assertThrows(IllegalStateException.class, app::requestLog);
        }
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }

    private static <T> T single(List<T> values) {
        assertEquals(1, values.size(), () -> "expected one entry, got " + values);
        return values.get(0);
    }
}
