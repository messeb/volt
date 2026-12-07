# Lifecycle

[Docs](README.md) › **Lifecycle**

```java
try (var app = Volt.port(8080).get("/", ctx -> ctx.text("hi")).start()) {
    System.out.println("listening on " + app.localPort());
    // ...
}   // close() stops the server
```

| Method | Does |
| --- | --- |
| `start()` | binds the port and returns immediately; requests run on virtual threads |
| `isRunning()`, `localPort()`, `localAddress()` | report the running server |
| `stop(Duration)` | stops accepting requests and waits up to the grace period |
| `close()` | stops with a grace period of five seconds (try-with-resources) |
| `stop()` | stops immediately, with no grace period |
| `shutdownHook(false)` | skips the JVM shutdown hook (set before `start()`) |

All configuration, including routes, middleware, and options, must happen
before `start()`; afterwards it throws `IllegalStateException`.

## Graceful shutdown

`start()` is non-blocking. Use `stop(Duration)` or try-with-resources for
graceful shutdown. A JVM shutdown hook is installed by default and can be
disabled before startup with `shutdownHook(false)`.

The JDK `HttpServer` shutdown API uses whole-second transport delays. Volt
rounds that transport delay down so `stop(Duration)` does not extend the
caller's grace period; sub-second grace therefore stops transport admission
immediately and cannot guarantee draining. Shutdown is best-effort, and
handlers that ignore interruption may outlive the requested grace period.
A [streamed response](responses.md#streamed-responses) that is still writing
when the grace period ends is cut off: its connection is closed and its writer
interrupted, so a long-lived event stream does not hold shutdown open.

## Virtual threads

Each request runs on its own virtual thread, so handlers use a plain blocking
style: call a database, read a file, or call another service directly. There is
no async API. Anything you share between requests, such as handlers, codecs,
and sinks, must be thread-safe.

## See also

- [Testing](testing.md): tests do not need to start a server at all.
- [Getting started](getting-started.md).

---

← [Testing](testing.md) · [Docs index](README.md) · Back to the [README](../README.md)
