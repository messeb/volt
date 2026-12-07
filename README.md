# Volt

[![PR](https://github.com/messeb/volt/actions/workflows/pr.yml/badge.svg)](https://github.com/messeb/volt/actions/workflows/pr.yml)
[![GitHub release](https://img.shields.io/github/v/release/messeb/volt)](https://github.com/messeb/volt/releases)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-21%2B-orange.svg)](https://adoptium.net/)

Volt is a small JDK 21+ HTTP framework with an Express-like fluent API. The core
uses `com.sun.net.httpserver`, virtual threads, and no mandatory runtime
dependencies.

Create an app with `Volt.create()` for port 8080, `Volt.create(port)` for an
explicit port, or the terse `Volt.port(port)` alias. All three return the same
fluent `Volt` API; the port is fixed at creation.

```java
Volt.create()
    .get("/users/{id}", ctx -> ctx.json(lookup(ctx.path("id"))))
    .start();
```

## Features

- **Fluent routing** — `get`, `post`, `put`, `delete`, `patch`, `head`, and
  `options`, with `{name}` path parameters, trailing wildcards, route
  groups, and opt-in trailing slash handling (`308` redirect or ignore).
- **Request data without ceremony** — path, query, header, form, and bounded
  body access from a single `Context`, with typed path and query numbers that
  answer `400` when malformed.
- **Authentication as a route option** — API key and bearer schemes, no
  configuration files.
- **JSON in the core** — a dependency-free codec behind a `JsonCodec`
  interface you can swap for Jackson.
- **CORS and exception mapping** — declarative policies and typed
  `HttpException` subclasses that map to the right status.
- **Middleware** — before and after filters, scoped to routes or groups.
- **Cookies** — read request cookies and set or clear response cookies, with
  `HttpOnly`, `SameSite=Lax`, and `Path=/` by default and attribute injection
  refused.
- **Downloads** — `ctx.attachment(filename)` sets `Content-Disposition` with
  safe quoting, UTF-8 names, and directories, control characters, and
  bidirectional overrides refused.
- **Content negotiation** — `ctx.accepts(...)` picks JSON or HTML from the
  `Accept` header like Express's `req.accepts`, adds `Vary: Accept`, and
  `NotAcceptable` answers `406`.
- **ETags** — weak `ETag`s on dynamic `GET` responses and `304 Not Modified`
  for a matching `If-None-Match`, opt-in with one call.
- **Compression** — gzip for text, JSON, XML, JavaScript, and SVG bodies,
  static files and class path resources included, when the client accepts it, with `Vary: Accept-Encoding`, opt-in with one call.
- **Request logging** — one line per request, with no query strings, headers,
  or client addresses in it.
- **Request IDs** — read a safe `X-Request-Id` or generate one, return it on
  every response, and end each request log line with it.
- **Security headers** — `nosniff`, `X-Frame-Options`, `Referrer-Policy`,
  and cross-origin isolation headers on every response, errors included, with
  opt-in CSP and HSTS.
- **Static files** — serve a directory like `express.static`, or resources
  packed in your jar, with traversal, dotfile, and symlink escapes refused.
- **Virtual threads** — a blocking programming model on JDK 21 virtual
  threads; no async API is exposed.
- **Testable without a socket** — `VoltTest` drives handlers in memory.
- **No mandatory runtime dependencies** — the core needs nothing beyond the
  JDK.

## Why Volt

| | Volt | Spring Boot / Quarkus | Javalin | Raw `HttpServer` |
| --- | --- | --- | --- | --- |
| Runtime dependencies | none | large tree | Jetty | none |
| Configuration | code only | annotations, DI, scanning | code | code |
| Routing | built in | built in | built in | manual |
| Auth primitives | built in | built in | via plugins | manual |
| Concurrency | virtual threads | thread pools or reactive | Jetty threads | manual |

Volt is aimed at services with a handful of endpoints, internal tools, embedded
local APIs, and teaching HTTP without a framework's cognitive load. It is not
aimed at high-throughput edge workloads — use a Netty-based stack for those.

## Installation

Volt packages are published to GitHub Packages. The snippet below pins the
current release; every published version is listed on the
[releases page](https://github.com/messeb/volt/releases).

```xml
<repositories>
    <repository>
        <id>github</id>
        <url>https://maven.pkg.github.com/messeb/volt</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>net.messeb</groupId>
        <artifactId>volt</artifactId>
        <version>1.12.0</version>
    </dependency>
</dependencies>
```

GitHub Packages requires Maven credentials. Configure a `github` server in
`~/.m2/settings.xml` using your GitHub username and a token with
`read:packages`. Never commit that token.

### Without a token

Every [GitHub Release](https://github.com/messeb/volt/releases) carries the
jar and its SHA-256 checksum, and release assets download without a token.
With JDK 21+ and nothing else, fetch the jar and the quick start, then run it:

<!-- release-download:start -->
```bash
curl -fLO https://github.com/messeb/volt/releases/download/v1.12.0/volt-1.12.0.jar
```

```bash
curl -fLO https://github.com/messeb/volt/releases/download/v1.12.0/volt-1.12.0.jar.sha256
```

```bash
sha256sum -c volt-1.12.0.jar.sha256
```

```bash
curl -fLO https://raw.githubusercontent.com/messeb/volt/v1.12.0/examples/QuickStart.java
```

```bash
API_KEY=change-me java -cp volt-1.12.0.jar QuickStart.java
```
<!-- release-download:end -->

On macOS, check the jar with `shasum -a 256 -c volt-*.jar.sha256` instead.
The jar works with `javac` and `java -cp`, or as a local dependency in any
build tool.

## Quick start

One file: a public health check and an endpoint protected by an API key. This
is [`examples/QuickStart.java`](examples/QuickStart.java), word for word.

<!-- quickstart:example:start -->
```java
import net.messeb.volt.Auth;
import net.messeb.volt.Env;
import net.messeb.volt.Volt;

public class QuickStart {
    record Greeting(String message) {
    }

    public static void main(String[] args) {
        String expectedKey = Env.get("API_KEY");
        Volt.port(Env.get("PORT", 8080))
                .apiKey("X-Api-Key", key -> Auth.constantTimeEquals(key, expectedKey))
                .get("/health", context -> context.text("ok"), Auth.none())
                .get("/hello/{name}", context -> context.json(
                        new Greeting("Hello, " + context.pathRequired("name"))))
                .start();
    }
}
```
<!-- quickstart:example:end -->

To try it without setting up a package token, run it from a clone with JDK 21+
and Maven:

```bash
git clone https://github.com/messeb/volt.git && cd volt
```

```bash
mvn -q compile
```

```bash
API_KEY=change-me java -cp target/classes examples/QuickStart.java
```

Then, from a second terminal:

```bash
curl -H 'X-Api-Key: change-me' localhost:8080/hello/Ada
```

The response is `{"message":"Hello, Ada"}`. Without the header the same
request returns `401`, and `/health` answers `ok` without a key.

CI runs these steps on every pull request in a fresh container with
[`scripts/quickstart-check.sh`](scripts/quickstart-check.sh). It fails if the
README block and the example file drift apart, and it reports the time from
build to first authenticated `200` in the job summary.

The equivalent explicit factory spelling is:

```java
var app = Volt.create(8080)
    .apiKey("X-Api-Key", Keys::isValid)
    .get("/users/{id}", ctx -> ctx.json(repo.find(ctx.path("id"))))
    .start();
```

The built-in JSON codec encodes scalars, string-keyed maps, collections, arrays,
enums, and records. Decoding supports scalar/array/enum/record class tokens,
untyped maps/lists, and `List`, `Set`, or string-keyed `Map` record components.
Record decoding is strict: missing and unknown properties, invalid UTF-8,
duplicate object keys, unsupported generic targets, and excessive nesting are
rejected. Configure another implementation with `server.jsonCodec(yourCodec)`
when an application needs general POJO binding. Configured `JsonCodec`, `Handler`,
and custom `RouteOption` instances are shared across concurrent virtual-thread
requests and must be thread-safe.

## Routing and request data

```java
var app = Volt.port(8080)
    .get("/search", ctx -> ctx.json(Map.of(
        "query", ctx.queryRequired("q"),
        "tags", ctx.queryAll("tag"),
        "active", ctx.queryBool("active", true))))
    .get("/files/*", ctx -> ctx.text(ctx.path("*")))
    .path("/api/v1", api -> api
        .get("/items/{id}", ctx -> ctx.text(ctx.pathRequired("id")))
        .get("/orders/{id}", ctx -> ctx.json(Map.of(
            "id", ctx.pathLong("id"),
            "page", ctx.queryInt("page", 1)))))
    .post("/form", ctx -> ctx.text(ctx.formParam("email")));
```

Request helpers include `header`, `headerRequired`, `contentType`, `userAgent`,
`bearerToken`, `bodyBytes`, and `bodyString`. Missing required values and invalid
typed parameters automatically become JSON `400` responses.

Typed numbers: `pathInt` and `pathLong` read a path parameter, `queryInt` and
`queryLong` a query parameter with a fallback. They accept an optional sign and
ASCII digits only, answer `400` for anything else or for values out of range
(never a silent wrap), and the error names the parameter, not the value.
`/orders/abc` is a `400`, where `Long.parseLong(ctx.path("id"))` would be a
`500`.
Each `Context` is request-confined: use it only during its handler/middleware
chain, and do not retain it or share it with application-created threads.

The request-body limit defaults to 1 MiB:

```java
Volt.port(8080).maxBodySize(2_000_000);
```

Oversized requests receive `413`. Request header limits can be tightened with
`maxRequestHeaders(count, bytes)`; the JDK transport only exposes headers after
parsing, so a reverse proxy should enforce wire-level limits for Internet-facing
deployments. Form helpers parse only
`application/x-www-form-urlencoded` bodies and reject malformed percent encoding
or invalid UTF-8.

Body and header limits bound raw bytes/fields, not decoded JSON object graphs,
form/query parameter counts, or request-line/path length. Internet-facing
deployments should enforce request-line and URI limits at a reverse proxy and
apply application-specific complexity limits before processing untrusted data.

Body and header limits bound raw bytes, not JSON/form token counts or expanded
object graphs, and Volt does not configure a request-line limit. Internet-facing
deployments should enforce request-line/body limits at a reverse proxy and apply
application-level collection/parameter limits for untrusted payloads.

### Trailing slashes

By default `/users/` and `/users` are different paths, so `GET /users/` is a
`404` when only `/users` is registered. Choose what happens instead:

```java
Volt.port(8080)
    .trailingSlash(TrailingSlash.REDIRECT) // or TrailingSlash.IGNORE
    .get("/users", ctx -> ctx.json(List.of()));
```

- `REDIRECT` answers `308 Permanent Redirect` to `/users`, keeping the query
  string. A `308` keeps the method and body, so a `POST` stays a `POST`.
- `IGNORE` routes `/users/` as `/users`, like Express's default. Before and
  after filters see the same path as the route, so a filter on `/admin` also
  guards `/admin/`.

Only one trailing slash is removed, and a route that matches the path as is
(such as `staticFiles` answering `/assets/` with `index.html`) always wins.
A path parameter never matches the empty segment after the slash in these
modes, so `/users/` reaches `/users`, not `/users/{id}` with an empty `id`. A
redirect target that would start with `//` or `/\` (another host, to a
browser) is never sent.

## Authentication

```java
var app = Volt.port(8080)
    .apiKey("X-Api-Key", key -> Auth.constantTimeEquals(key, expectedKey))
    .get("/health", ctx -> ctx.text("ok"), Auth.none())
    .get("/account", ctx -> ctx.text(ctx.attribute("apiKey")))
    .get("/admin", ctx -> ctx.text("admin"),
        Auth.bearer(adminTokens::contains))
    .get("/download", ctx -> ctx.text("file"),
        Auth.query("api_key", downloadKeys::contains));
```

Failed authentication returns `401`, a `WWW-Authenticate` header, and a safe JSON
error without invoking the route. Volt's built-in auth failures and debug
descriptions do not include key values. Applications and validators must avoid
putting keys in exception messages or logs; `Auth.mask(key)` is available for
application debug messages.

Prefer a header or bearer credential in production: query-string keys can leak
through browser history, access logs, and proxy telemetry. `constantTimeEquals`
avoids early-exit equality checks by comparing hashes, but hashing work still
scales with input length; enforce a reasonable credential-length limit.
Applications remain responsible for rotation, hashed-at-rest key storage where
applicable, and avoiding logs of the raw `apiKey` attribute.

## Responses, middleware, CORS, and errors

```java
var app = Volt.port(8080)
    .before("/api/*", ctx -> ctx.attribute("started", System.nanoTime()))
    .after("/api/*", ctx -> ctx.header("X-Service", "catalog"))
    .cors(Cors.allowOrigin("https://app.example.com")
        .allowMethods("GET", "POST")
        .allowHeaders("Content-Type")
        .allowCredentials())
    .get("/api/page", ctx -> ctx.html("<h1>Volt</h1>"))
    .get("/old", ctx -> ctx.redirect("/api/page"))
    .exception(NoSuchElementException.class,
        (error, ctx) -> ctx.status(404).json(Map.of("error", "not found")));
```

`before` middleware can short-circuit by selecting a response. Matching `after`
middleware runs in registration order for normal, short-circuited, mapped-error,
and routing-error responses once the request path has parsed. Failures during
earlier request validation/path parsing, or inside `after` middleware itself, do
not restart the complete `after` chain. `Context` response mutation is confined
to the request handler thread. Throw `BadRequest`, `Unauthorized`, `NotFound`,
`MethodNotAllowed`, `PayloadTooLarge`, or another `HttpException` for an
automatic status and safe JSON error. Unmapped exceptions become a generic
`500`; details are logged but never sent to the client.

CORS response headers do not provide authorization. Use explicit origins when
possible; `allowAll().allowCredentials()` reflects the requesting origin rather
than emitting the invalid `*` plus credentials combination.

Error handling resets the selected response and its headers before mapping the
failure. Headers from `requestIds()` and `securityHeaders()` are added again to
the error response; other required headers should be restored by an exception
mapper or matching `after` middleware. Configured CORS headers
are reapplied separately to error responses.

## Static files

```java
Volt.port(8080)
    .staticFiles("/assets", Path.of("public"), Auth.none())
    .get("/api/health", ctx -> ctx.text("ok"))
    .start();
```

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

The files form an ordinary route, so middleware, CORS, and default route
options apply. With an app-wide `apiKey` or `bearerAuth`, files need the key
too, unless you pass `Auth.none()` as above. A more specific route under the
same prefix, such as `/api/health` next to `staticFiles("/", ...)`, wins.

### From the class path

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
pass a `ClassLoader` as the third argument to use another one. Only resources in
directories and jar files are served.

## Request logging

```java
Volt.port(8080)
    .requestLog()
    .get("/users/{id}", ctx -> ctx.json(repo.find(ctx.path("id"))))
    .start();
```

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

An entry leaves out the query string, which can carry credentials such as
`Auth.query` keys, all headers, and the client IP address, which is personal
data. The path stays percent-encoded, so a request cannot forge line breaks in
the log, and paths longer than 512 characters are shortened.

## Cookies

```java
Volt.port(8080)
    .post("/login", ctx -> ctx
        .cookie(Cookie.of("session", newSessionId())
            .secure(true)
            .maxAge(Duration.ofHours(8)))
        .text("signed in"))
    .get("/me", ctx -> ctx.text(ctx.cookie("session")))
    .post("/logout", ctx -> ctx.clearCookie("session").empty());
```

`ctx.cookie(name)` returns a request cookie (`null` if absent) and
`ctx.cookies()` all of them; values are returned as sent, without URL decoding.
Malformed pairs in the `Cookie` header are skipped, not turned into errors.

`ctx.cookie(name, value)` and `ctx.cookie(Cookie)` add a `Set-Cookie` header.
Cookies are `HttpOnly`, `SameSite=Lax`, and `Path=/` unless you change that;
`Secure` is opt-in because plain-HTTP development servers would drop the cookie,
so turn it on behind TLS. `ctx.clearCookie(name)` deletes a cookie with
`Max-Age=0`; pass a `Cookie` with the same path and domain to clear one set
elsewhere.

Names must be HTTP tokens and values RFC 6265 cookie characters (no spaces,
quotes, commas, semicolons, or backslashes), so a value cannot inject
attributes; encode other data, for example with Base64 URL encoding. Name and
value together are limited to 4096 bytes. `SameSite=None` needs `Secure`, and
the `__Secure-` and `__Host-` name prefix rules are enforced. Error messages
and `Cookie.toString()` name the cookie but never contain its value. Cookies
are not signed or encrypted: store an opaque session ID, not data you trust.
Like other headers, a cookie set before an exception is dropped from the error
response.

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
`invoice\u202Etxt.exe` look like `invoiceexe.txt`), malformed UTF-16, blank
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

## ETags and 304 Not Modified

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

The tag is `W/"<length>-<hash>"`, built from the body's length and the first
128 bits of its SHA-256 digest, so it reveals nothing the body does not. A
handler that sets its own valid `ETag`, such as a version number, keeps it, no
hash is computed, and that tag is compared instead. Comparison is weak, as RFC
9110 requires for `If-None-Match`; `*` and comma-separated lists work, and a
malformed `If-None-Match` never matches and never fails the request. A `304`
keeps the other headers (`Cache-Control`, `Set-Cookie`, request IDs, security
headers) and drops `Content-Type`. Static files and class path resources keep
their `Last-Modified` handling, and errors, redirects, other statuses, and other
methods are left alone. ETags are off by default.

## Compression

```java
Volt.port(8080)
    .compression()
    .get("/api/items", ctx -> ctx.json(items()))
    .get("/account", ctx -> ctx.header("Cache-Control", "no-store, no-transform")
        .html(accountPage(ctx)))
    .start();
```

`compression()` gzips response bodies of 1024 bytes or more, like Express's
`compression` middleware, when the request's `Accept-Encoding` accepts gzip.
`compression(minimumBytes)` sets another minimum. It covers bodies held in
memory (`text`, `html`, `json`, `bytes`) of any status that has a body, errors
included, and only compressible types: `text/*`, JSON (`+json` too), XML
(`+xml` too), JavaScript, and SVG. Images, archives, and unknown types are sent
as they are, and so is any body that gzip would not make smaller. Gzip uses
`java.util.zip`, so there is no dependency.

Static files and class path resources (`staticFiles`, `staticResources`) follow
the same rules for type and minimum size, and are gzipped while they stream, so
a large bundle never sits in memory. A gzipped file is sent without
`Content-Length`, `HEAD` gets the same headers as `GET`, and `304 Not Modified`
stays bodyless. Unlike an in-memory body, a streamed file cannot be compared
with its gzip size first, so a text file that does not compress can grow by a
few bytes.

`Accept-Encoding` is parsed strictly: `gzip;q=0` refuses gzip even next to
`*`, and a malformed field means no compression. Every response that could have
been compressed gets `Vary: Accept-Encoding`, so a shared cache does not hand a
gzipped body to a client that cannot read it. A strong `ETag` becomes weak when
the body is compressed, and `etags()` still answers `304` for either encoding.

A response is left alone when its handler sets `Content-Encoding` or
`Cache-Control: no-transform`. Use `no-transform` for pages that reflect
request input next to a secret such as a CSRF token: compression can leak the
secret through the response size (the BREACH attack). Compression is off by
default; if a proxy in front of Volt already compresses, leave it off.

## Request IDs

```java
Volt.port(8080)
    .requestIds()
    .requestLog()
    .get("/orders/{id}", ctx -> ctx.json(Map.of("requestId", ctx.requestId())))
    .start();
```

`requestIds()` gives every request an ID. If the request carries a single
`X-Request-Id` of 1 to 128 characters from `A-Z a-z 0-9 - _ . : + / = @`, as a
proxy or gateway sends it, Volt keeps it; otherwise it generates a random UUID.
Values with spaces, control characters, separators, or other characters are
replaced rather than echoed, so the ID cannot inject headers or forge log lines.

The ID is available as `ctx.requestId()` (`null` when request IDs are off), is
sent back in the same header on every response, including `404`, `431`,
authentication failures, and mapped errors, and ends the `requestLog()` line:
`GET /orders/7 200 3 ms id=4f0c...`. Use `requestIds("X-Correlation-Id")` for
another header name. Custom `requestLog(sink)` entries do not carry the ID yet.

## Security headers

```java
Volt.port(8080)
    .securityHeaders()
    .get("/health", ctx -> ctx.json(Map.of("status", "ok")))
    .start();
```

`securityHeaders()` adds these headers to every response, like `helmet()` in
Express:

| Header | Value |
| --- | --- |
| `X-Content-Type-Options` | `nosniff` |
| `X-Frame-Options` | `DENY` |
| `Referrer-Policy` | `no-referrer` |
| `Cross-Origin-Opener-Policy` | `same-origin` |
| `Cross-Origin-Resource-Policy` | `same-origin` |

They are also sent on `404`, `405`, `431`, authentication failures, mapped
errors, `500`, static files, and `304`, which a header set in middleware does
not survive. A response that sets one of these headers itself keeps its value,
so one route can relax a header. `Content-Security-Policy` and
`Strict-Transport-Security` are opt-in, because a policy depends on the pages
you serve and HSTS only belongs behind TLS:

```java
Volt.port(8080).securityHeaders(SecurityHeaders.defaults()
    .contentSecurityPolicy("default-src 'self'")
    .strictTransportSecurity(Duration.ofDays(365), true)
    .without("Cross-Origin-Resource-Policy")
    .header("Permissions-Policy", "camera=()"));
```

Header names must be HTTP tokens and values must not contain line breaks or
other control characters; `Content-Length`, `Transfer-Encoding`, and
`Connection` are refused.

## Tests

`VoltTest` dispatches through the real router and `Context` with an in-memory
`HttpExchange`, so tests use no sockets or external client dependency:

```java
@Test
void createsUser() {
    try (var app = Volt.port(0)
            .shutdownHook(false)
            .post("/users", ctx -> ctx.status(201).json(ctx.body(User.class)))) {
        var response = VoltTest.request(app)
            .header("X-Request-Id", "test-1")
            .json(new User("Ada", 36))
            .post("/users");

        assertEquals(201, response.status());
        assertEquals(new User("Ada", 36), response.body(User.class));
    }
}
```

The client does not start or bind the network transport. It supports text,
bytes, JSON, forms, repeated headers, redirects-as-responses, and timeouts.
`request.json(value)` and `response.body(Person.class)` automatically use the
server's configured codec; overloads accepting a `JsonCodec` can override it for
an individual assertion.

`VoltTest` exercises Volt's router and context, not the JDK network parser. It
does not reproduce transport-added headers, real addresses, chunking, socket
timing, or parser behavior. Its timeout interrupts the in-memory handler, unlike
a socket-client timeout that may leave server work running.

## Lifecycle

`start()` is non-blocking. Use `stop(Duration)` or try-with-resources for graceful
shutdown. A JVM shutdown hook is installed by default and can be disabled before
startup with `shutdownHook(false)`. The JDK `HttpServer` shutdown API uses
whole-second transport delays. Volt rounds that transport delay down so
`stop(Duration)` does not extend the caller's grace period; sub-second grace
therefore stops transport admission immediately and cannot guarantee draining.
Shutdown is best-effort, and handlers that ignore interruption may outlive the
requested grace period.

## Current scope

This snapshot does not yet provide built-in rate limiting, metrics, TLS
configuration, or a packaged Jackson adapter. Middleware hooks and
`JsonCodec` allow applications to supply those concerns without changing the
core. PRD startup, heap, throughput, and sub-50-KB jar figures remain targets,
not verified guarantees; the current core jar is above the proposed size target.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) and the
[Code of Conduct](CODE_OF_CONDUCT.md).

## Support and security

Ask questions in [Discussions](https://github.com/messeb/volt/discussions), or
see [SUPPORT.md](SUPPORT.md). Report vulnerabilities privately as described in
[SECURITY.md](SECURITY.md).

## License

Volt is licensed under the [MIT License](LICENSE).
