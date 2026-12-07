package net.messeb.volt;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StreamTest {

    @Test
    void writerBodyIsSentWithItsContentTypeAndNoLength() {
        try (var app = app().get("/report", context -> context.stream(output -> {
            for (int row = 1; row <= 3; row++) {
                output.write(("row " + row + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }, "text/csv; charset=utf-8"))) {
            var response = VoltTest.request(app).get("/report");
            assertEquals(200, response.status());
            assertEquals("row 1\nrow 2\nrow 3\n", response.bodyString());
            assertEquals("text/csv; charset=utf-8", response.header("Content-Type"));
            assertNull(response.header("Content-Length"));
        }
    }

    @Test
    void inputStreamIsCopiedAndClosed() {
        byte[] data = new byte[200_000];
        for (int index = 0; index < data.length; index++) {
            data[index] = (byte) index;
        }
        var input = new TrackingInput(data);
        try (var app = app().get("/blob", context -> context.stream(input, "application/octet-stream"))) {
            var response = VoltTest.request(app).get("/blob");
            assertEquals(200, response.status());
            assertArrayEquals(data, response.bodyBytes());
            assertEquals("application/octet-stream", response.header("Content-Type"));
            assertTrue(input.closed.get());
        }
    }

    @Test
    void anExistingContentTypeIsKeptAndStatusAndDefaultHeadersApply() {
        try (var app = app().securityHeaders().requestIds()
                .get("/feed", context -> context.status(201)
                        .header("Content-Type", "application/x-ndjson")
                        .stream(output -> output.write("{}\n".getBytes(StandardCharsets.UTF_8)),
                                "text/plain"))) {
            var response = VoltTest.request(app).get("/feed");
            assertEquals(201, response.status());
            assertEquals("application/x-ndjson", response.header("Content-Type"));
            assertEquals("nosniff", response.header("X-Content-Type-Options"));
            assertTrue(response.header("X-Request-Id") != null);
            assertEquals("{}\n", response.bodyString());
        }
    }

    @Test
    void writerRunsAfterFiltersOnce() {
        var events = new CopyOnWriteArrayList<String>();
        try (var app = app()
                .get("/s", context -> {
                    events.add("handler");
                    context.stream(output -> {
                        events.add("writer");
                        output.write('x');
                    }, "text/plain");
                })
                .after(context -> {
                    events.add("after");
                    context.header("X-After", "yes");
                })) {
            var response = VoltTest.request(app).get("/s");
            assertEquals("x", response.bodyString());
            assertEquals("yes", response.header("X-After"));
            assertEquals(List.of("handler", "after", "writer"), events);
        }
    }

    @Test
    void headDoesNotRunTheWriterAndClosesTheInput() {
        var ran = new AtomicBoolean();
        var input = new TrackingInput("body".getBytes(StandardCharsets.UTF_8));
        try (var app = app()
                .head("/w", context -> context.stream(output -> ran.set(true), "text/plain"))
                .head("/i", context -> context.stream(input, "text/plain"))) {
            var writer = VoltTest.request(app).head("/w");
            assertEquals(200, writer.status());
            assertEquals("text/plain", writer.header("Content-Type"));
            assertEquals(0, writer.bodyBytes().length);
            assertFalse(ran.get());

            assertEquals(200, VoltTest.request(app).head("/i").status());
            assertTrue(input.closed.get());
        }
    }

    @Test
    void anExceptionMapperReplacesTheStreamAndTheInputIsClosed() {
        var ran = new AtomicBoolean();
        var input = new TrackingInput("secret".getBytes(StandardCharsets.UTF_8));
        try (var app = app()
                .get("/w", context -> {
                    context.stream(output -> ran.set(true), "text/plain");
                    throw new IllegalArgumentException("bad");
                })
                .get("/i", context -> {
                    context.stream(input, "text/plain");
                    throw new IllegalArgumentException("bad");
                })
                .exception(IllegalArgumentException.class, (failure, context) -> context.status(400).text("mapped"))) {
            var writer = VoltTest.request(app).get("/w");
            assertEquals(400, writer.status());
            assertEquals("mapped", writer.bodyString());
            assertFalse(ran.get());

            var stream = VoltTest.request(app).get("/i");
            assertEquals("mapped", stream.bodyString());
            assertTrue(input.closed.get());
        }
    }

    @Test
    void aFailingWriterAbortsTheResponseWithoutLeakingDetails() {
        var logged = new CopyOnWriteArrayList<RequestLog>();
        try (var app = app().requestLog(logged::add).get("/fail", context -> context.stream(output -> {
            output.write("partial".getBytes(StandardCharsets.UTF_8));
            throw new IllegalStateException("database password=hunter2");
        }, "text/plain"))) {
            var failure = assertThrows(IllegalStateException.class, () -> VoltTest.request(app).get("/fail"));
            assertEquals("streamed response was aborted after its headers were sent", failure.getMessage());
            assertEquals(1, logged.size());
            assertEquals(200, logged.get(0).status());
            // The app keeps serving after an aborted stream.
            assertThrows(IllegalStateException.class, () -> VoltTest.request(app).get("/fail"));
        }
    }

    @Test
    void etagsAndCompressionLeaveStreamsAlone() {
        String text = "a".repeat(10_000);
        try (var app = app().etags().compression()
                .get("/s", context -> context.stream(
                        output -> output.write(text.getBytes(StandardCharsets.UTF_8)), "text/plain"))) {
            var response = VoltTest.request(app).header("Accept-Encoding", "gzip").get("/s");
            assertEquals(text, response.bodyString());
            assertNull(response.header("ETag"));
            assertNull(response.header("Content-Encoding"));
            assertNull(response.header("Vary"));
        }
    }

    @Test
    void closingTheStreamEndsTheWritersOutputAndLeakedStreamsFail() {
        var leaked = new AtomicReference<OutputStream>();
        try (var app = app().get("/s", context -> context.stream(output -> {
            output.write('a');
            output.close();
            assertThrows(IOException.class, () -> output.write('b'));
            leaked.set(output);
        }, "text/plain"))) {
            assertEquals("a", VoltTest.request(app).get("/s").bodyString());
            assertThrows(IOException.class, () -> leaked.get().write('c'));
            assertThrows(IOException.class, () -> leaked.get().flush());
        }
    }

    @Test
    void bodylessStatusesAndSecondBodiesAreRefused() {
        var closedOnRefusal = new TrackingInput(new byte[] {1});
        var failures = new CopyOnWriteArrayList<Throwable>();
        try (var app = app()
                .get("/before", context -> {
                    context.status(204);
                    try {
                        context.stream(closedOnRefusal, "text/plain");
                    } catch (IllegalStateException failure) {
                        failures.add(failure);
                    }
                })
                .get("/after", context -> {
                    context.stream(output -> output.write('x'), "text/plain");
                    try {
                        context.status(304);
                    } catch (IllegalStateException failure) {
                        failures.add(failure);
                    }
                    try {
                        context.text("again");
                    } catch (IllegalStateException failure) {
                        failures.add(failure);
                    }
                    try {
                        context.stream(output -> output.write('y'), "text/plain");
                    } catch (IllegalStateException failure) {
                        failures.add(failure);
                    }
                })) {
            assertEquals(204, VoltTest.request(app).get("/before").status());
            assertTrue(closedOnRefusal.closed.get());
            var after = VoltTest.request(app).get("/after");
            assertEquals(200, after.status());
            assertEquals("x", after.bodyString());
            assertEquals(4, failures.size());
        }
    }

    @Test
    void argumentsAreValidated() {
        var input = new TrackingInput(new byte[0]);
        var failures = new CopyOnWriteArrayList<Throwable>();
        try (var app = app().get("/", context -> {
            failures.add(assertThrows(NullPointerException.class,
                    () -> context.stream((StreamWriter) null, "text/plain")));
            failures.add(assertThrows(NullPointerException.class,
                    () -> context.stream((InputStream) null, "text/plain")));
            failures.add(assertThrows(IllegalArgumentException.class,
                    () -> context.stream(output -> { }, "text/plain\r\nX-Injected: 1")));
            failures.add(assertThrows(IllegalArgumentException.class,
                    () -> context.stream(input, "text/plain\nX-Injected: 1")));
            assertFalse(context.responded());
            context.text("ok");
        })) {
            var response = VoltTest.request(app).get("/");
            assertEquals("ok", response.bodyString());
            assertNull(response.header("X-Injected"));
            assertEquals(4, failures.size());
            assertTrue(input.closed.get());
        }
    }

    @Test
    void flushedChunksReachTheClientWhileTheWriterIsStillRunning() throws Exception {
        var release = new CountDownLatch(1);
        var app = app().get("/events", context -> context.stream(output -> {
            output.write("data: one\n\n".getBytes(StandardCharsets.UTF_8));
            output.flush();
            if (!release.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("not released");
            }
            output.write("data: two\n\n".getBytes(StandardCharsets.UTF_8));
        }, "text/event-stream")).start();
        try {
            try (var socket = new Socket("127.0.0.1", app.localPort())) {
                socket.setSoTimeout(10_000);
                socket.getOutputStream().write(
                        "GET /events HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                InputStream in = socket.getInputStream();
                String first = readUntil(in, "data: one\n\n");
                assertTrue(first.toLowerCase().contains("transfer-encoding: chunked"), first);
                assertTrue(first.contains("text/event-stream"), first);
                release.countDown();
                String rest = readUntil(in, "0\r\n\r\n");
                assertTrue(rest.contains("data: two\n\n"), rest);
            }
        } finally {
            app.stop();
        }
    }

    @Test
    void anAbortedStreamDropsTheConnectionWithoutTheLastChunk() throws Exception {
        var app = app().get("/fail", context -> context.stream(output -> {
            output.write("partial".getBytes(StandardCharsets.UTF_8));
            output.flush();
            throw new IllegalStateException("internal detail");
        }, "text/plain")).start();
        try {
            try (var socket = new Socket("127.0.0.1", app.localPort())) {
                socket.setSoTimeout(10_000);
                socket.getOutputStream().write(
                        "GET /fail HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                String received = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
                assertTrue(received.contains("partial"), received);
                assertFalse(received.endsWith("0\r\n\r\n"), received);
                assertFalse(received.contains("internal detail"), received);
            }

            var client = HttpClient.newHttpClient();
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.localPort() + "/fail")).build();
            var failure = assertThrows(IOException.class,
                    () -> client.send(request, HttpResponse.BodyHandlers.ofString()));
            assertInstanceOf(IOException.class, failure);
        } finally {
            app.stop();
        }
    }

    @Test
    void stopEndsAnOpenStream() throws Exception {
        var started = new CountDownLatch(1);
        var app = app().get("/forever", context -> context.stream(output -> {
            output.write("data: hello\n\n".getBytes(StandardCharsets.UTF_8));
            output.flush();
            started.countDown();
            new CountDownLatch(1).await();
        }, "text/event-stream")).start();
        try (var socket = new Socket("127.0.0.1", app.localPort())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(
                    "GET /forever HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            assertTrue(started.await(10, TimeUnit.SECONDS));
            long begin = System.nanoTime();
            app.stop(Duration.ofMillis(200));
            assertTrue(Duration.ofNanos(System.nanoTime() - begin).compareTo(Duration.ofSeconds(5)) < 0);
            String received = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
            assertFalse(received.endsWith("0\r\n\r\n"), received);
        } finally {
            app.stop();
        }
    }

    private static String readUntil(InputStream in, String marker) throws IOException {
        var buffer = new StringBuilder();
        while (!buffer.toString().contains(marker)) {
            int next = in.read();
            if (next < 0) {
                throw new IOException("connection closed before " + marker.strip() + ": " + buffer);
            }
            buffer.append((char) next);
        }
        return buffer.toString();
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }

    private static final class TrackingInput extends ByteArrayInputStream {
        final AtomicBoolean closed = new AtomicBoolean();

        TrackingInput(byte[] data) {
            super(data);
        }

        @Override
        public void close() throws IOException {
            closed.set(true);
            super.close();
        }
    }
}
