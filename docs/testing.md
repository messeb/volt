# Testing

[Docs](README.md) › **Testing**

`VoltTest` dispatches through the real router and `Context` with an in-memory
`HttpExchange`, so tests use no sockets, no ports, and no HTTP client
dependency.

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

## The client

| Request | Response |
| --- | --- |
| `header`, `addHeader` | `status()` |
| `body(String)`, `body(byte[])`, `json(value)`, `form(String)` | `header(name)`, `headerAll(name)`, `headers()` |
| `timeout(Duration)` | `bodyBytes()`, `bodyString()`, `body(Type.class)` |
| `get`, `post`, `put`, `delete`, `patch`, `head`, `options`, `send(method, path)` | |

The client does not start or bind the network transport. It supports text,
bytes, JSON, forms, repeated headers, redirects-as-responses, and timeouts.
`request.json(value)` and `response.body(Person.class)` automatically use the
server's configured [JSON codec](json.md); overloads accepting a `JsonCodec`
can override it for an individual assertion.

Use `Volt.port(0).shutdownHook(false)` and try-with-resources so each test
gets its own app and cleans up. `VoltTest` runs the whole request, including
[after middleware](middleware.md) and the [request log](observability.md),
before it returns, so everything recorded is already visible to assertions.

## Limits

`VoltTest` exercises Volt's router and context, not the JDK network parser. It
does not reproduce transport-added headers, real addresses, chunking, socket
timing, or parser behavior. Its timeout interrupts the in-memory handler,
unlike a socket-client timeout that may leave server work running. When the
transport matters, start the app on port `0` and use `java.net.http.HttpClient`
against `localPort()`.

## See also

- [Lifecycle](lifecycle.md) for starting and stopping real servers.
- [Getting started](getting-started.md).

---

← [Security](security.md) · [Docs index](README.md) · [Lifecycle](lifecycle.md) →
