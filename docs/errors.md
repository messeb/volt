# Errors

[Docs](README.md) › **Errors**

Throw an exception and Volt answers with the right status and a small JSON
body. Internal details never reach the client.

```java
Volt.port(8080)
    .get("/users/{id}", ctx -> ctx.json(users.find(ctx.pathLong("id"))
        .orElseThrow(() -> new NotFound("user"))))
    .exception(NoSuchElementException.class,
        (error, ctx) -> ctx.status(404).json(Map.of("error", "not found")))
    .start();
```

## Built-in HTTP exceptions

| Exception | Status |
| --- | --- |
| `BadRequest` | `400` |
| `Unauthorized` | `401`, with `WWW-Authenticate` |
| `NotFound` | `404` |
| `MethodNotAllowed` | `405`, with `Allow` |
| `NotAcceptable` | `406`, with `Vary: Accept` |
| `PayloadTooLarge` | `413` |
| `RequestHeaderFieldsTooLarge` | `431` |
| `new HttpException(status, message)` | any status, optionally with headers |

The body is `{"error":"<message>"}`. Volt itself raises these for missing
required parameters, bad typed numbers, malformed JSON or forms, unknown paths,
wrong methods, and oversized requests.

## Exception mappers

`exception(Type.class, (error, ctx) -> ...)` turns your own exceptions into
responses. The mapper for the closest type in the class hierarchy wins. A
mapper registered for `HttpException` or one of its subclasses can also reshape
Volt's own errors.

Unmapped exceptions become a generic `500` with `{"error":"internal server
error"}`; the details are logged, never sent. If a mapper itself throws, the
response is that generic `500` too.

## What an error response keeps

Error handling resets the selected response and its headers before mapping the
failure, so a half-built success response never leaks into an error:

- Headers from `requestIds()` and `securityHeaders()` are added again.
- Configured [CORS](cors.md) headers are reapplied, so a browser can read the
  error.
- Anything else, such as a cookie or a custom header set before the exception,
  is dropped. Restore what you need in an exception mapper or a matching
  [`after` filter](middleware.md).

## See also

- [Authentication](authentication.md) for how `401` is answered.
- [Observability](observability.md): failed requests are logged with their
  final status.

---

← [Middleware](middleware.md) · [Docs index](README.md) · [Authentication](authentication.md) →
