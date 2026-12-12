# Responses

[Docs](README.md) › **Responses**

A handler selects exactly one response body. Every helper returns the
`Context`, so calls chain.

```java
Volt.port(8080)
    .get("/hello", ctx -> ctx.text("hello"))
    .get("/page", ctx -> ctx.html("<h1>Volt</h1>"))
    .post("/items", ctx -> ctx.status(201).header("Location", "/items/7").json(item))
    .get("/logo", ctx -> ctx.bytes(logoPng, "image/png"))
    .delete("/items/{id}", ctx -> ctx.status(204).empty())
    .get("/old", ctx -> ctx.redirect("/page"))
    .start();
```

| Helper | Sends |
| --- | --- |
| `text(String)` | `text/plain; charset=utf-8` |
| `html(String)` | `text/html; charset=utf-8` |
| `json(Object)` | `application/json; charset=utf-8`, via the [JSON codec](json.md) |
| `bytes(byte[], contentType)` | raw bytes with your content type |
| `stream(writer, contentType)`, `stream(inputStream, contentType)` | a chunked body written as it is produced, see [Streamed responses](#streamed-responses) |
| `empty()` | no body |
| `redirect(location)`, `redirect(location, status)` | `302`, or any `3xx`, with `Location` |
| `status(int)` | the status code; set it before the body |
| `header(name, value)`, `addHeader(name, value)` | replace or append a header |
| `attachment()`, `attachment(filename)` | `Content-Disposition`, see [Downloads](#downloads) |
| `cookie(...)`, `clearCookie(...)` | `Set-Cookie`, see [Cookies](cookies.md) |

Selecting a second body throws, and so does a body on a status that forbids one
(`204`, `304`). Header names and values are validated, so a value cannot
inject a line break. A handler that selects nothing answers `200` with an empty
body.

Responses are written after the [after middleware](middleware.md) has run, so
it can still change headers. Throwing an exception instead of responding sends
an error; see [Errors](errors.md).

## Streamed responses

```java
Volt.port(8080)
    .get("/export.csv", ctx -> ctx
        .attachment("export.csv")
        .stream(output -> {
            for (Order order : orders.all()) {
                output.write((order.id() + "," + order.total() + "\n").getBytes(UTF_8));
            }
        }, "text/csv; charset=utf-8"))
    .get("/backup", ctx -> ctx.stream(blobs.open("backup.tar"), "application/x-tar"))
    .start();
```

`ctx.stream(writer, contentType)` sends a body that is written while it is
produced, so a large export or a proxied download never sits in memory, like
writing to Express's `res` or Javalin's `ctx.result(InputStream)`. The
`StreamWriter` runs once, after the [after middleware](middleware.md) and any
[exception mapper](errors.md), when the status and headers are sent; the body
goes out with `Transfer-Encoding: chunked` and no `Content-Length`. Call
`output.flush()` to push what was written so far to the client, for example
one event at a time:

```java
Volt.port(8080)
    .get("/events", ctx -> ctx
        .header("Cache-Control", "no-store")
        .stream(output -> {
            for (int tick = 1; tick <= 3; tick++) {
                output.write(("data: tick " + tick + "\n\n").getBytes(UTF_8));
                output.flush();
                Thread.sleep(1_000);
            }
        }, "text/event-stream"))
    .start();
```

`ctx.stream(inputStream, contentType)` copies a stream to its end. Volt always
closes it: after it is sent, when an exception mapper replaces the response,
for `HEAD`, and when `stream` itself throws.

- **Failures.** If the writer throws, or the client goes away, the connection
  is closed without the body's final chunk, so a client or proxy sees a
  cut-off response rather than a complete one. Nothing about the failure is
  written to the client. The failure is logged at `WARNING`, or at `DEBUG`
  when the client disconnected, and the request log records the status that
  was sent.
- **The stream.** `close()` ends the writer's output, not the response. The
  stream is valid only until the writer returns; writes after that throw
  `IOException`. Writes from several threads are serialized.
- **What is skipped.** `HEAD` gets the headers and the writer does not run.
  [ETags](etags.md) and [compression](compression.md) leave streamed bodies
  alone, because the length is unknown and buffering would hold back events.
- **Rules.** As for other bodies, a second body or a status without one
  (`204`, `304`) throws, before or after `stream`.
- **Lifecycle.** A writer runs on the request's virtual thread for as long as
  it writes. `stop()` closes open connections and interrupts writers that are
  still running after the grace period; see [Lifecycle](lifecycle.md).

## Downloads

```java
Volt.port(8080)
    .get("/reports/{id}", ctx -> ctx
        .attachment("Bericht " + ctx.path("id") + ".csv")
        .bytes(csv(ctx.path("id")), "text/csv; charset=utf-8"))
    .start();
```

`ctx.attachment()` sets `Content-Disposition: attachment`, so a browser saves
the response instead of showing it, like Express's `res.attachment()`.
`ctx.attachment(filename)` also suggests a file name. Unlike Express, it does
not change `Content-Type`; set that with `bytes`, `text`, or `json` as usual.
Serving a user's uploaded file as an attachment also keeps the browser from
rendering it inside your site.

Only the part after the last `/` or `\` is used, so `../../etc/passwd` becomes
`passwd` and server paths never reach the browser. A name in printable ASCII
without `"`, `\`, or `%` is sent as `filename="..."`. Any other name, such as
`Bericht März.csv`, is sent as an ASCII fallback with `_` in place of the other
characters plus a UTF-8 `filename*` (RFC 6266 and RFC 8187), which current
browsers prefer. Control characters, bidirectional controls (which can make
`invoice‮txt.exe` look like `invoiceexe.txt`), malformed UTF-16, blank
names, `.`, `..`, and names over 255 UTF-8 bytes throw
`IllegalArgumentException`, so a hostile stored name fails the request with
`500` instead of reaching the header. Like other headers, the header is dropped
when the handler throws.

## Content negotiation

```java
Volt.port(8080)
    .get("/orders/{id}", ctx -> {
        Order order = orders.find(ctx.path("id"));
        String type = ctx.accepts("application/json", "text/html");
        if (type == null) {
            throw new NotAcceptable();
        }
        if (type.equals("text/html")) {
            ctx.html(render(order));
        } else {
            ctx.json(order);
        }
    })
    .start();
```

`ctx.accepts(types...)` returns the type the client prefers, exactly as you
passed it, or `null` when the client accepts none of them, like Express's
`req.accepts()`. A request without `Accept` gets the first type. The header is
read as RFC 9110 describes: `q` weights (`q=0` refuses), `type/*` and `*/*`
ranges, and the most specific matching range decides an offer's weight, so
`text/*, text/html;q=0` refuses HTML. Ties go to the higher-weighted range, the
more specific one, the earlier one in `Accept`, then the order of your
arguments. Invalid list members are skipped, and a range with parameters such
as `text/html;level=1` matches no offer. Offers must be concrete
`type/subtype` names without wildcards or parameters; anything else throws
`IllegalArgumentException`.

The response now depends on `Accept`, so `accepts` adds `Vary: Accept` and a
shared cache keeps the variants apart. An error response starts with fresh
headers; `NotAcceptable` is a `406` that carries `Vary: Accept` again and does
not echo the request's `Accept` value.

## See also

- [ETags and 304](etags.md) and [Compression](compression.md), which work on
  the response after the handler and skip streamed bodies.
- [Static files](static-files.md) for files on disk or on the class path,
  with caching headers.
- [Security headers](security.md#security-headers), added to every response.

---

← [JSON](json.md) · [Docs index](README.md) · [Middleware](middleware.md) →
