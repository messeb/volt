package net.messeb.volt;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AttachmentTest {

    @Test
    void marksTheResponseAsADownloadWithoutAName() {
        try (var app = app().get("/export", context -> context.attachment().text("a,b\n1,2\n"))) {
            var response = VoltTest.request(app).get("/export");

            assertEquals(200, response.status());
            assertEquals("attachment", response.header("Content-Disposition"));
            assertEquals("text/plain; charset=utf-8", response.header("Content-Type"));
            assertEquals("a,b\n1,2\n", response.bodyString());
        }
    }

    @Test
    void suggestsAPlainAsciiNameAsAQuotedFilename() {
        try (var app = app().get("/export", context -> context
                .attachment("report 2026-12.csv")
                .bytes("a,b\n".getBytes(), "text/csv"))) {
            var response = VoltTest.request(app).get("/export");

            assertEquals("attachment; filename=\"report 2026-12.csv\"", response.header("Content-Disposition"));
            assertEquals("text/csv", response.header("Content-Type"));
        }
    }

    @Test
    void encodesNonAsciiNamesWithAnAsciiFallback() {
        assertEquals("attachment; filename=\"Bericht M_rz.csv\"; filename*=UTF-8''Bericht%20M%C3%A4rz.csv",
                Context.contentDisposition("Bericht März.csv"));
        assertEquals("attachment; filename=\"__.txt\"; filename*=UTF-8''%E6%97%A5%E6%9C%AC.txt",
                Context.contentDisposition("日本.txt"));
        assertEquals("attachment; filename=\"_.png\"; filename*=UTF-8''%F0%9F%98%80.png",
                Context.contentDisposition("😀.png"));
    }

    @Test
    void neverLetsQuotesBackslashesOrPercentIntoTheQuotedName() {
        String quoted = Context.contentDisposition("x\"; filename=\"evil.exe");
        assertEquals("attachment; filename=\"x_; filename=_evil.exe\"; filename*=UTF-8''x%22%3B%20filename%3D%22evil.exe",
                quoted);
        assertEquals("attachment; filename=\"100_.txt\"; filename*=UTF-8''100%25.txt",
                Context.contentDisposition("100%.txt"));
        assertEquals("attachment; filename=\"b.txt\"", Context.contentDisposition("a\\b.txt"));
    }

    @Test
    void dropsDirectoriesFromTheSuggestedName() {
        assertEquals("attachment; filename=\"passwd\"", Context.contentDisposition("../../etc/passwd"));
        assertEquals("attachment; filename=\"a.csv\"", Context.contentDisposition("C:\\reports\\a.csv"));
        assertEquals("attachment; filename=\"a.csv\"", Context.contentDisposition("/srv/x\\y/a.csv"));
    }

    @Test
    void rejectsNamesThatCouldInjectOrSpoof() {
        for (String hostile : new String[] {
                "a\r\nSet-Cookie: x=1", "a\nb", "a\u0000b", "a\tb", "a\u007fb", "a\u0085b",
                "invoice\u202Etxt.exe", "a\u2066b", "a\u200Fb", "a\u061Cb",
                "bad\uD800", "bad\uDC00x", "", " ", ".", "..", "dir/", "dir\\..", "x/ ",
                "a".repeat(256), "ä".repeat(128)}) {
            assertThrows(IllegalArgumentException.class, () -> Context.contentDisposition(hostile), hostile);
        }
        assertEquals("attachment; filename=\"" + "a".repeat(255) + "\"", Context.contentDisposition("a".repeat(255)));
        assertTrue(Context.contentDisposition("ä".repeat(127)).endsWith("%C3%A4"));
    }

    @Test
    void handlerErrorsBecomeA500WithoutEchoingTheName() {
        try (var app = app().get("/export", context -> context.attachment("secret\r\nX: 1").text("x"))) {
            var response = VoltTest.request(app).get("/export");

            assertEquals(500, response.status());
            assertNull(response.header("Content-Disposition"));
            assertFalse(response.bodyString().contains("secret"));
        }
    }

    @Test
    void rejectsNullAndLaterCallsReplaceEarlierOnes() {
        try (var app = app().get("/export", context -> {
            assertThrows(NullPointerException.class, () -> context.attachment(null));
            context.attachment("first.csv").attachment("second.csv").text("ok");
        })) {
            var response = VoltTest.request(app).get("/export");

            assertEquals(200, response.status());
            assertEquals(List.of("attachment; filename=\"second.csv\""),
                    response.headerAll("Content-Disposition"));
        }
    }

    @Test
    void worksOverARealSocket() throws Exception {
        try (var app = app()
                .get("/export", context -> context.attachment("Bericht März.csv").bytes("a\n".getBytes(), "text/csv"))
                .start()) {
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.localPort() + "/export")).build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());
            assertEquals("attachment; filename=\"Bericht M_rz.csv\"; filename*=UTF-8''Bericht%20M%C3%A4rz.csv",
                    response.headers().firstValue("Content-Disposition").orElseThrow());
            assertEquals("a\n", response.body());
        }
    }

    private static Volt app() {
        return Volt.port(0).shutdownHook(false);
    }
}
