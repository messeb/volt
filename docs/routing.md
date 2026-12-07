# Routing and request data

[Docs](README.md) › **Routing and request data**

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

## Routes

| Method | Registers |
| --- | --- |
| `get`, `post`, `put`, `delete`, `patch`, `head`, `options` | one route for that method |
| `route(HttpMethod, path, handler)` | the same, with the method as a value |
| `path(prefix, group -> ...)` | a group of routes under a prefix; groups nest |

- `{name}` matches one path segment: `ctx.path("name")`.
- A trailing `*` matches the rest of the path: `ctx.path("*")`.
- More specific routes win: a static segment beats `{param}`, which beats `*`.
- Registering the same method and path shape twice throws.
- A path that matches with another method answers `405` with an `Allow` header;
  `HEAD` falls back to the `GET` route.
- Every route takes route options, such as `Auth.none()`, as trailing
  arguments. See [Authentication](authentication.md).

## Request data

| Helper | Returns |
| --- | --- |
| `path(name)`, `pathRequired(name)` | a path parameter |
| `pathInt(name)`, `pathLong(name)` | a typed path parameter |
| `query(name)`, `query(name, fallback)`, `queryRequired(name)`, `queryAll(name)` | query parameters |
| `queryInt`, `queryLong`, `queryBool` (with a fallback) | typed query parameters |
| `header(name)`, `headerRequired(name)`, `headerAll(name)`, `headers()` | request headers |
| `contentType()`, `userAgent()`, `bearerToken()` | common headers |
| `formParam(name)`, `formParams(name)` | `application/x-www-form-urlencoded` fields |
| `bodyBytes()`, `bodyString()`, `body(Type.class)` | the body, bounded by `maxBodySize` |
| `cookie(name)`, `cookies()` | request cookies, see [Cookies](cookies.md) |
| `accepts(types...)` | content negotiation, see [Responses](responses.md#content-negotiation) |
| `method()`, `uri()`, `requestPath()`, `remoteAddress()` | the request itself |
| `attribute(name)`, `attribute(name, value)` | per-request values shared with [middleware](middleware.md) |

Missing required values and invalid typed parameters automatically become JSON
`400` responses. `body(Type.class)` decodes JSON with the configured
[JSON codec](json.md).

### Typed numbers

`pathInt` and `pathLong` read a path parameter, `queryInt` and `queryLong` a
query parameter with a fallback. They accept an optional sign and ASCII digits
only, answer `400` for anything else or for values out of range (never a
silent wrap), and the error names the parameter, not the value. `/orders/abc`
is a `400`, where `Long.parseLong(ctx.path("id"))` would be a `500`.

### `Context` is request-confined

Each `Context` belongs to one request: use it only during its handler and
middleware chain, and do not retain it or share it with threads your
application creates.

## Limits

The request-body limit defaults to 1 MiB:

```java
Volt.port(8080).maxBodySize(2_000_000);
```

Oversized requests receive `413`. Request header limits can be tightened with
`maxRequestHeaders(count, bytes)`; requests over them receive `431`. The JDK
transport only exposes headers after parsing, so a reverse proxy should enforce
wire-level limits for Internet-facing deployments. Form helpers parse only
`application/x-www-form-urlencoded` bodies and reject malformed percent
encoding or invalid UTF-8.

Body and header limits bound raw bytes and fields, not decoded JSON object
graphs, form or query parameter counts, or request-line and path length, and
Volt does not configure a request-line limit. Internet-facing deployments
should enforce request-line, URI, and body limits at a reverse proxy and apply
application-level collection and parameter limits to untrusted payloads.

## Trailing slashes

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
(such as `staticFiles` answering `/assets/` with `index.html`) always wins. A
path parameter never matches the empty segment after the slash in these modes,
so `/users/` reaches `/users`, not `/users/{id}` with an empty `id`. A redirect
target that would start with `//` or `/\` (another host, to a browser) is never
sent.

## See also

- [Responses](responses.md): what a handler sends back.
- [Middleware](middleware.md): code that runs before and after routes.
- [Static files](static-files.md): serving a directory or class path resources.

---

← [Getting started](getting-started.md) · [Docs index](README.md) · [JSON](json.md) →
