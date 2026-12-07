# Compression

[Docs](README.md) › **Compression**

Gzip responses when the client accepts it, opt-in with one call.

```java
Volt.port(8080)
    .compression()
    .get("/api/items", ctx -> ctx.json(items()))
    .get("/account", ctx -> ctx.header("Cache-Control", "no-store, no-transform")
        .html(accountPage(ctx)))
    .start();
```

## What is compressed

`compression()` gzips response bodies of 1024 bytes or more, like Express's
`compression` middleware, when the request's `Accept-Encoding` accepts gzip.
`compression(minimumBytes)` sets another minimum. It covers bodies held in
memory (`text`, `html`, `json`, `bytes`) of any status that has a body, errors
included, and only compressible types: `text/*`, JSON (`+json` too), XML
(`+xml` too), JavaScript, and SVG. Images, archives, and unknown types are sent
as they are, and so is any body that gzip would not make smaller.
[Streamed bodies](responses.md#streamed-responses) (`ctx.stream`) are never
compressed. Gzip uses
`java.util.zip`, so there is no dependency.

## Static files and class path resources

[Static files and class path resources](static-files.md) (`staticFiles`,
`staticResources`) follow the same rules for type and minimum size, and are
gzipped while they stream, so a large bundle never sits in memory. A gzipped
file is sent without `Content-Length`, `HEAD` gets the same headers as `GET`,
and `304 Not Modified` stays bodyless. Unlike an in-memory body, a streamed
file cannot be compared with its gzip size first, so a text file that does not
compress can grow by a few bytes.

## Negotiation and caches

`Accept-Encoding` is parsed strictly: `gzip;q=0` refuses gzip even next to
`*`, and a malformed field means no compression. Every response that could have
been compressed gets `Vary: Accept-Encoding`, so a shared cache does not hand a
gzipped body to a client that cannot read it. A strong `ETag` becomes weak when
the body is compressed, and [`etags()`](etags.md) still answers `304` for
either encoding.

## Opting out

A response is left alone when its handler sets `Content-Encoding` or
`Cache-Control: no-transform`. Use `no-transform` for pages that reflect
request input next to a secret such as a CSRF token: compression can leak the
secret through the response size (the BREACH attack). Compression is off by
default; if a proxy in front of Volt already compresses, leave it off.

## See also

- [ETags and 304](etags.md), the other bandwidth saver.
- [Static files](static-files.md).

---

← [Static files](static-files.md) · [Docs index](README.md) · [ETags and 304](etags.md) →
