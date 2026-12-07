# ETags and 304 Not Modified

[Docs](README.md) › **ETags and 304**

Let polling clients skip unchanged payloads, opt-in with one call.

```java
Volt.port(8080)
    .etags()
    .get("/api/items", ctx -> ctx.json(items()))
    .get("/api/config", ctx -> ctx.header("ETag", "\"v" + configVersion() + "\"")
        .json(config()))
    .start();
```

`etags()` adds a weak `ETag` to `200` responses to `GET` and `HEAD` whose body
is held in memory (`text`, `html`, `json`, `bytes`, `empty`), like Express's
default `etag` setting. When the request's `If-None-Match` matches, Volt sends
`304 Not Modified` without the body, so a client that polls an unchanged
resource gets a few hundred bytes instead of the whole payload. The handler
still runs: ETags save bandwidth, not work.

## How tags are built and compared

The tag is `W/"<length>-<hash>"`, built from the body's length and the first
128 bits of its SHA-256 digest, so it reveals nothing the body does not. A
handler that sets its own valid `ETag`, such as a version number, keeps it, no
hash is computed, and that tag is compared instead. Comparison is weak, as RFC
9110 requires for `If-None-Match`; `*` and comma-separated lists work, and a
malformed `If-None-Match` never matches and never fails the request.

## What a 304 keeps

A `304` keeps the other headers (`Cache-Control`, `Set-Cookie`, request IDs,
security headers) and drops `Content-Type`. [Static files and class path
resources](static-files.md) keep their `Last-Modified` handling, and errors,
redirects, other statuses, and other methods are left alone. ETags are off by
default.

## See also

- [Compression](compression.md): a compressed body gets a weak tag.
- [Responses](responses.md) for setting your own `ETag` header.

---

← [Compression](compression.md) · [Docs index](README.md) · [Observability](observability.md) →
