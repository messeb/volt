# Middleware

[Docs](README.md) › **Middleware**

Before and after filters run around your routes. They are plain `Handler`s, so
anything a route can do, a filter can do.

```java
var app = Volt.port(8080)
    .before("/api/*", ctx -> ctx.attribute("started", System.nanoTime()))
    .after("/api/*", ctx -> ctx.header("X-Service", "catalog"))
    .get("/api/page", ctx -> ctx.html("<h1>Volt</h1>"));
```

| Method | Runs |
| --- | --- |
| `before(handler)`, `before(path, handler)` | before the route, for all paths or matching ones |
| `after(handler)`, `after(path, handler)` | after the route and before the response is written |

Paths use the same patterns as [routes](routing.md#routes): `{param}` and a
trailing `*`.

## Order and short-circuiting

- Filters run in registration order.
- A `before` filter that selects a response, such as `ctx.status(403).text("no")`,
  stops the chain: later `before` filters and the route do not run.
- Matching `after` filters run for normal, short-circuited, mapped-error, and
  routing-error (`404`, `405`) responses, once the request path has parsed.
- Failures during earlier request validation or path parsing, or inside an
  `after` filter itself, do not restart the `after` chain.
- `Context` response mutation is confined to the request's handler thread.

Use `ctx.attribute(name, value)` to hand values from a filter to the route,
for example a start time or an authenticated principal.

## Route options

Route options wrap a single route's handler, rather than running for a path
pattern. [Authentication](authentication.md) is one; build your own with
`RouteOption.of(key, next -> ctx -> { ...; next.handle(ctx); })`, pass it to a
route, or make it the default with `routeOption(option)`. Options with the same
key replace each other, so a route can override an app-wide default.

## See also

- [Errors](errors.md): what happens when a filter or route throws.
- [CORS](cors.md): registered as a `before` filter for all paths.
- [Observability](observability.md): built-in request logs and IDs instead of
  hand-written filters.

---

← [Responses](responses.md) · [Docs index](README.md) · [Errors](errors.md) →
