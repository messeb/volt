# Getting started

[Docs](README.md) › **Getting started**

From nothing to a running, authenticated endpoint in a few minutes. You need
JDK 21 or newer; Maven is only needed to build from source.

## Install

Volt is published to GitHub Packages and attached to every GitHub Release. The
[README](../README.md#-install) has the Maven snippet and the token-free
download, both pinned to the current release.

- **Maven or Gradle:** add the `github` repository and the `net.messeb:volt`
  dependency. GitHub Packages needs a token with `read:packages` in a `github`
  server entry of `~/.m2/settings.xml`. Never commit that token.
- **No build tool, no token:** download `volt-X.Y.Z.jar` and its `.sha256`
  from the [releases page](https://github.com/messeb/volt/releases), check it
  with `sha256sum -c` (`shasum -a 256 -c` on macOS), and run single-file
  programs with `java -cp volt-X.Y.Z.jar App.java`.

## Create an app

```java
Volt.create()                 // port 8080
Volt.create(9090)             // an explicit port
Volt.port(9090)               // the terse alias
Volt.port(0)                  // any free port; read it with localPort()
```

All three return the same fluent `Volt` API, and the port is fixed at creation.
Configure everything (routes, middleware, options), then call `start()`, which
returns immediately. Configuration methods throw `IllegalStateException` once
the server has started.

```java
var app = Volt.create(8080)
    .apiKey("X-Api-Key", Keys::isValid)
    .get("/users/{id}", ctx -> ctx.json(repo.find(ctx.path("id"))))
    .start();
```

## Run the quick start from a clone

The [quick start](../README.md#-quick-start) is
[`examples/QuickStart.java`](../examples/QuickStart.java): a public health
check and an endpoint protected by an API key.

```bash
git clone https://github.com/messeb/volt.git && cd volt
mvn -q compile
API_KEY=change-me java -cp target/classes examples/QuickStart.java
```

Then, from a second terminal:

```bash
curl -H 'X-Api-Key: change-me' localhost:8080/hello/Ada
```

The response is `{"message":"Hello, Ada"}`. Without the header the same request
returns `401`, and `/health` answers `ok` without a key.

CI runs these steps on every pull request in a fresh container with
[`scripts/quickstart-check.sh`](../scripts/quickstart-check.sh). It fails if
the README block and the example file drift apart, and it reports the time from
build to first authenticated `200` in the job summary.

## Configuration from the environment

`Env` reads environment variables without ceremony:

```java
String key = Env.get("API_KEY");          // throws if missing
int port = Env.get("PORT", 8080);         // typed, with a fallback
boolean debug = Env.get("DEBUG", false);
```

A value that does not parse as the requested type throws, naming the variable,
so a typo fails at startup instead of at the first request.

## Where to go next

- [Routing and request data](routing.md) for paths, parameters, and bodies.
- [Authentication](authentication.md) to protect routes.
- [Testing](testing.md) to drive your handlers without a socket.

---

[Docs index](README.md) · Next: [Routing and request data](routing.md) →
