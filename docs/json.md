# JSON

[Docs](README.md) › **JSON**

JSON is in the core, with no dependency: `ctx.json(value)` writes it and
`ctx.body(Type.class)` reads it.

```java
record User(String name, int age) {
}

Volt.port(8080)
    .post("/users", ctx -> {
        User user = ctx.body(User.class);        // 400 if malformed
        ctx.status(201).json(user);              // application/json; charset=utf-8
    })
    .start();
```

## The built-in codec

The built-in codec encodes scalars, string-keyed maps, collections, arrays,
enums, and records. Decoding supports scalar, array, enum, and record class
tokens, untyped maps and lists, and `List`, `Set`, or string-keyed `Map` record
components.

Record decoding is strict: missing and unknown properties, invalid UTF-8,
duplicate object keys, unsupported generic targets, and excessive nesting are
rejected. A body that does not decode becomes a `400` with the generic message
`malformed JSON request body`; the parser's details are not sent to the client.

## Bring your own codec

`JsonCodec` has two methods, `encode(Object)` and `decode(byte[], Class)`.
Plug in Jackson, Gson, or anything else when an application needs general POJO
binding:

```java
Volt.port(8080).jsonCodec(new JacksonCodec(objectMapper));
```

[`VoltTest`](testing.md) uses the server's configured codec for
`request.json(value)` and `response.body(Type.class)`.

## Thread safety

Configured `JsonCodec`, `Handler`, and custom `RouteOption` instances are
shared across concurrent virtual-thread requests and must be thread-safe.

## See also

- [Routing and request data](routing.md#request-data) for the other body helpers.
- [Responses](responses.md) for `text`, `html`, and `bytes`.
- [Errors](errors.md) for how a `400` is shaped.

---

← [Routing and request data](routing.md) · [Docs index](README.md) · [Responses](responses.md) →
