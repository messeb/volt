# Observability: request logs and request IDs

[Docs](README.md) › **Observability**

One log line per request and a correlation ID on every response, each opt-in
with one call, with nothing personal in either.

```java
Volt.port(8080)
    .requestIds()
    .requestLog()
    .get("/orders/{id}", ctx -> ctx.json(Map.of("requestId", ctx.requestId())))
    .start();
```

## Request logging

`requestLog()` writes one line per request, such as `GET /users/42 200 3 ms`,
to the `System.Logger` named `net.messeb.volt.RequestLog` at level `INFO`. By
default that is `java.util.logging`, and any logging library with a
`System.Logger` bridge picks it up. To handle entries yourself, pass a sink:

```java
Volt.port(8080)
    .requestLog(entry -> metrics.record(entry.method(), entry.status(), entry.duration()));
```

Each `RequestLog` carries the method, the path, the final status, and the
duration. It is recorded after the response is written, so it covers every
request, including `404`, `405`, `413`, `431`, mapped errors, authentication
failures, and middleware that answers early. The sink runs on the request's
virtual thread and must be thread-safe; if it throws, Volt logs the failure and
the response is unaffected.

### What is left out

An entry leaves out the query string, which can carry credentials such as
`Auth.query` keys, all headers, and the client IP address, which is personal
data. The path stays percent-encoded, so a request cannot forge line breaks in
the log, and paths longer than 512 characters are shortened.

## Request IDs

`requestIds()` gives every request an ID. If the request carries a single
`X-Request-Id` of 1 to 128 characters from `A-Z a-z 0-9 - _ . : + / = @`, as a
proxy or gateway sends it, Volt keeps it; otherwise it generates a random UUID.
Values with spaces, control characters, separators, or other characters are
replaced rather than echoed, so the ID cannot inject headers or forge log
lines.

The ID is available as `ctx.requestId()` (`null` when request IDs are off), is
sent back in the same header on every response, including `404`, `431`,
authentication failures, and mapped errors, and ends the `requestLog()` line:
`GET /orders/7 200 3 ms id=4f0c...`. Use `requestIds("X-Correlation-Id")` for
another header name. Custom `requestLog(sink)` entries do not carry the ID yet.

## See also

- [Errors](errors.md): what a failed request answers.
- [Security](security.md): what Volt keeps out of logs and responses.

---

← [ETags and 304](etags.md) · [Docs index](README.md) · [Security](security.md) →
