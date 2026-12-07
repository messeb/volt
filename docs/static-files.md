# Static files

[Docs](README.md) › **Static files**

Serve a directory like `express.static`, or a web UI packed in your jar.

```java
Volt.port(8080)
    .staticFiles("/assets", Path.of("public"), Auth.none())
    .get("/api/health", ctx -> ctx.text("ok"))
    .start();
```

## From a directory

`staticFiles(prefix, directory)` serves the files below `directory` for `GET`
and `HEAD`: `/assets/app.js` answers with `public/app.js`, and `/assets/` or a
subdirectory answers with its `index.html`. Use `/` as the prefix to serve a
whole site. Files are streamed, not loaded into memory, with a `Content-Type`
from their extension (`application/octet-stream` when unknown),
`X-Content-Type-Options: nosniff`, and `Last-Modified`. A request with a
matching `If-Modified-Since` gets `304 Not Modified`.

Everything outside the directory answers `404`, the same as a missing file:
`..` and `.` segments in any encoding (`%2e%2e`, `..%2F`), backslashes, colons,
NUL bytes, dotfiles and dot-directories such as `.env` and `.git`, and symbolic
links whose target lies outside the directory. There are no directory listings
and no redirects.

The files form an ordinary route, so [middleware](middleware.md),
[CORS](cors.md), and default route options apply. With an app-wide `apiKey` or
`bearerAuth`, files need the key too, unless you pass `Auth.none()` as above. A
more specific route under the same prefix, such as `/api/health` next to
`staticFiles("/", ...)`, wins.

## From the class path

```java
Volt.port(8080)
    .staticResources("/", "public", Auth.none())
    .start();
```

`staticResources(prefix, root)` serves the resources below `root` on the class
path, so a single jar can carry its web UI: put the files in
`src/main/resources/public` and `/app.js` answers with `public/app.js`, from
`target/classes` during development and from inside the jar in production. It
behaves like `staticFiles`: the same headers, `304` handling, `index.html` for
directories, no listings, and `404` for everything it refuses. `Last-Modified`
is sent when the jar entry or file records a time.

The root must be a resource directory such as `public` or `static/web`; the
class path root itself is refused, because it holds your classes and
configuration. Resources come from the current thread's context class loader;
pass a `ClassLoader` as the third argument to use another one. Only resources
in directories and jar files are served.

## Compression

With [`compression()`](compression.md) on, JavaScript, CSS, HTML, JSON, SVG,
and other text files are gzipped while they stream.

## See also

- [Compression](compression.md) for the rules and limits.
- [Routing](routing.md#trailing-slashes) for how `/assets/` and trailing
  slashes interact.
- [Security](security.md) for what else Volt refuses by default.

---

← [Cookies](cookies.md) · [Docs index](README.md) · [Compression](compression.md) →
