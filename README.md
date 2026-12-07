<p align="center">
  <img src="docs/assets/volt-banner.svg" alt="Volt: Express-like HTTP for Java 21, zero dependencies" width="760">
</p>

<p align="center">
  <a href="https://github.com/messeb/volt/actions/workflows/pr.yml"><img src="https://github.com/messeb/volt/actions/workflows/pr.yml/badge.svg" alt="PR"></a>
  <a href="https://github.com/messeb/volt/releases"><img src="https://img.shields.io/github/v/release/messeb/volt" alt="GitHub release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="License: MIT"></a>
  <a href="https://adoptium.net/"><img src="https://img.shields.io/badge/Java-21%2B-orange.svg" alt="Java 21+"></a>
  <img src="https://img.shields.io/badge/runtime%20dependencies-0-brightgreen.svg" alt="Runtime dependencies: 0">
</p>

<p align="center">
  <b>A small HTTP framework for JDK 21+ with an Express-like fluent API.</b><br>
  Built on <code>com.sun.net.httpserver</code> and virtual threads. No annotations, no DI, no runtime dependencies.
</p>

<p align="center">
  <a href="#-quick-start">Quick start</a> ·
  <a href="#-features">Features</a> ·
  <a href="#-install">Install</a> ·
  <a href="docs/README.md">Documentation</a> ·
  <a href="#-why-volt">Why Volt</a>
</p>

---

```java
import net.messeb.volt.Volt;

public class Hello {
    public static void main(String[] args) {
        Volt.port(8080)
            .get("/hello/{name}", ctx -> ctx.text("Hello, " + ctx.path("name")))
            .start();
    }
}
```

```console
$ java -cp volt.jar Hello.java
$ curl localhost:8080/hello/Ada
Hello, Ada
```

One file, one jar, the JDK. That's the whole stack.

## ⚡ Quick start

A public health check and an endpoint protected by an API key. This is
[`examples/QuickStart.java`](examples/QuickStart.java), word for word, and CI
runs it in a clean container on every pull request.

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

```console
$ curl -H 'X-Api-Key: change-me' localhost:8080/hello/Ada
{"message":"Hello, Ada"}
$ curl -s -o /dev/null -w '%{http_code}\n' localhost:8080/hello/Ada
401
$ curl localhost:8080/health
ok
```

Run it with the [token-free download](#without-a-token) below, or from a clone
as shown in [Getting started](docs/getting-started.md#run-the-quick-start-from-a-clone).

## ✨ Features

<table>
<tr>
<td width="33%" valign="top">

**🛣️ Routing**<br>
`get`, `post`, … with `{params}`, wildcards, groups, typed numbers, and
trailing-slash handling.<br>
[Routing guide →](docs/routing.md)

</td>
<td width="33%" valign="top">

**📨 Request data**<br>
Query, headers, forms, cookies, and bounded bodies from one `Context`;
malformed input is a clean `400`.<br>
[Request data →](docs/routing.md#request-data)

</td>
<td width="33%" valign="top">

**🧾 JSON in the core**<br>
A strict, dependency-free codec for records, maps, and lists. Swap in
Jackson in one line.<br>
[JSON guide →](docs/json.md)

</td>
</tr>
<tr>
<td valign="top">

**🔐 Authentication**<br>
API keys, bearer tokens, and public routes as route options. Keys never
show up in errors.<br>
[Auth guide →](docs/authentication.md)

</td>
<td valign="top">

**🧩 Middleware & errors**<br>
`before` and `after` filters, typed `HttpException`s, exception mappers,
and no stack traces on the wire.<br>
[Middleware →](docs/middleware.md) · [Errors →](docs/errors.md)

</td>
<td valign="top">

**🌍 CORS & cookies**<br>
Declarative CORS policies; cookies with `HttpOnly` and `SameSite=Lax` by
default.<br>
[CORS →](docs/cors.md) · [Cookies →](docs/cookies.md)

</td>
</tr>
<tr>
<td valign="top">

**📁 Static files**<br>
Serve a directory or a UI packed in your jar, with traversal, dotfile, and
symlink escapes refused.<br>
[Static files →](docs/static-files.md)

</td>
<td valign="top">

**🚀 Compression & ETags**<br>
Opt-in gzip, static files included, and `304 Not Modified` for polling
clients.<br>
[Compression →](docs/compression.md) · [ETags →](docs/etags.md)

</td>
<td valign="top">

**🛡️ Security headers**<br>
A `helmet()`-style set on every response, errors included; opt-in CSP and
HSTS.<br>
[Security →](docs/security.md)

</td>
</tr>
<tr>
<td valign="top">

**🔎 Observability**<br>
One privacy-respecting log line per request and an `X-Request-Id` on every
response.<br>
[Observability →](docs/observability.md)

</td>
<td valign="top">

**🧪 Socket-free tests**<br>
`VoltTest` drives the real router in memory: no port, no HTTP client.<br>
[Testing →](docs/testing.md)

</td>
<td valign="top">

**🧵 Virtual threads**<br>
Write plain blocking code; every request gets its own virtual thread. No
async API.<br>
[Lifecycle →](docs/lifecycle.md)

</td>
</tr>
</table>

## 🗺️ A tour in one chain

Everything below is built in and opt-in, so you only pay for what you use:

```java
String apiKey = Env.get("API_KEY");

Volt.port(8080)
    .requestIds()                                   // X-Request-Id on every response
    .requestLog()                                   // GET /api/orders/7 200 3 ms id=...
    .securityHeaders()                              // nosniff, DENY, no-referrer, ...
    .compression()                                  // gzip when the client accepts it
    .etags()                                        // 304 for unchanged JSON
    .trailingSlash(TrailingSlash.REDIRECT)          // /api/orders/ -> 308 /api/orders
    .cors(Cors.allowOrigin("https://app.example.com"))
    .apiKey(key -> Auth.constantTimeEquals(key, apiKey))
    .staticResources("/", "public", Auth.none())    // the web UI inside your jar
    .get("/health", ctx -> ctx.text("ok"), Auth.none())
    .path("/api", api -> api
        .get("/orders", ctx -> ctx.json(orders.page(ctx.queryInt("page", 1))))
        .get("/orders/{id}", ctx -> ctx.json(orders.find(ctx.pathLong("id"))))
        .post("/orders", ctx -> ctx.status(201).json(orders.create(ctx.body(NewOrder.class)))))
    .exception(OrderNotFound.class,
        (error, ctx) -> ctx.status(404).json(Map.of("error", "order not found")))
    .start();
```

## 📦 Install

Volt is published to GitHub Packages, and every
[GitHub Release](https://github.com/messeb/volt/releases) carries the jar and
its SHA-256 checksum.

### Maven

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
        <version>1.13.0</version>
    </dependency>
</dependencies>
```

GitHub Packages requires Maven credentials. Configure a `github` server in
`~/.m2/settings.xml` using your GitHub username and a token with
`read:packages`. Never commit that token.

### Without a token

Release assets download without a token. With JDK 21+ and nothing else, fetch
the jar and the quick start, then run it:

<!-- release-download:start -->
```bash
curl -fLO https://github.com/messeb/volt/releases/download/v1.13.0/volt-1.13.0.jar
```

```bash
curl -fLO https://github.com/messeb/volt/releases/download/v1.13.0/volt-1.13.0.jar.sha256
```

```bash
sha256sum -c volt-1.13.0.jar.sha256
```

```bash
curl -fLO https://raw.githubusercontent.com/messeb/volt/v1.13.0/examples/QuickStart.java
```

```bash
API_KEY=change-me java -cp volt-1.13.0.jar QuickStart.java
```
<!-- release-download:end -->

On macOS, check the jar with `shasum -a 256 -c volt-*.jar.sha256` instead. The
jar works with `javac` and `java -cp`, or as a local dependency in any build
tool.

## 🧪 Test without a socket

```java
@Test
void greets() {
    try (var app = Volt.port(0).shutdownHook(false)
            .get("/hello/{name}", ctx -> ctx.text("Hello, " + ctx.path("name")))) {
        var response = VoltTest.request(app).get("/hello/Ada");

        assertEquals(200, response.status());
        assertEquals("Hello, Ada", response.bodyString());
    }
}
```

No port, no HTTP client dependency, the real router. More in the
[testing guide](docs/testing.md).

## 🤔 Why Volt

| | Volt | Spring Boot / Quarkus | Javalin | Raw `HttpServer` |
| --- | --- | --- | --- | --- |
| Runtime dependencies | none | large tree | Jetty | none |
| Configuration | code only | annotations, DI, scanning | code | code |
| Routing | built in | built in | built in | manual |
| Auth primitives | built in | built in | via plugins | manual |
| Concurrency | virtual threads | thread pools or reactive | Jetty threads | manual |

Volt is aimed at services with a handful of endpoints, internal tools, embedded
local APIs, and teaching HTTP without a framework's cognitive load. It is not
aimed at high-throughput edge workloads: use a Netty-based stack for those.

## 📚 Documentation

| | Guides |
| --- | --- |
| **Start** | [Getting started](docs/getting-started.md) |
| **Build** | [Routing and request data](docs/routing.md) · [JSON](docs/json.md) · [Responses](docs/responses.md) · [Middleware](docs/middleware.md) · [Errors](docs/errors.md) |
| **Protect** | [Authentication](docs/authentication.md) · [CORS](docs/cors.md) · [Cookies](docs/cookies.md) · [Security](docs/security.md) |
| **Serve** | [Static files](docs/static-files.md) · [Compression](docs/compression.md) · [ETags and 304](docs/etags.md) |
| **Run** | [Observability](docs/observability.md) · [Testing](docs/testing.md) · [Lifecycle](docs/lifecycle.md) |

The [documentation index](docs/README.md) describes every guide.

## 🧭 Current scope

This snapshot does not yet provide built-in rate limiting, metrics, TLS
configuration, or a packaged Jackson adapter. Middleware hooks and `JsonCodec`
allow applications to supply those concerns without changing the core. PRD
startup, heap, throughput, and sub-50-KB jar figures remain targets, not
verified guarantees; the current core jar is above the proposed size target.

## 🤝 Contributing

Contributions are welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md), a
[good first issue](https://github.com/messeb/volt/issues?q=is%3Aissue+is%3Aopen+label%3A%22good+first+issue%22),
and the [Code of Conduct](CODE_OF_CONDUCT.md). See the
[changelog](CHANGELOG.md) for what changed in each release.

## 🛟 Support and security

Ask questions in [Discussions](https://github.com/messeb/volt/discussions), or
see [SUPPORT.md](SUPPORT.md). Report vulnerabilities privately as described in
[SECURITY.md](SECURITY.md).

## 📄 License

Volt is licensed under the [MIT License](LICENSE).
