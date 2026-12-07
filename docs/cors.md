# CORS

[Docs](README.md) › **CORS**

Let browser code on another origin call your API with a declarative policy.

```java
Volt.port(8080)
    .cors(Cors.allowOrigin("https://app.example.com")
        .allowMethods("GET", "POST")
        .allowHeaders("Content-Type")
        .exposeHeaders("X-Request-Id")
        .allowCredentials()
        .maxAge(Duration.ofMinutes(10)))
    .get("/api/items", ctx -> ctx.json(items()))
    .start();
```

| Builder | Sets |
| --- | --- |
| `Cors.allowOrigin(origin)`, `Cors.allowOrigins(origins...)` | the allowed origins |
| `Cors.allowAll()` | any origin |
| `allowMethods(methods...)` | `Access-Control-Allow-Methods` (default: all common methods) |
| `allowHeaders(headers...)` | `Access-Control-Allow-Headers` |
| `exposeHeaders(headers...)` | `Access-Control-Expose-Headers` |
| `allowCredentials()` | `Access-Control-Allow-Credentials: true` |
| `maxAge(duration)` | how long a browser caches the preflight |

`cors(policy)` registers a `before` filter for every path. A preflight
(`OPTIONS` with `Access-Control-Request-Method`) is answered with `204` before
routing, so you do not need `options` routes. Requests from an origin the
policy does not allow get no CORS headers.

## Safety notes

- CORS response headers do not provide authorization. A server still answers a
  request a browser would block; protect data with
  [authentication](authentication.md).
- Use explicit origins when possible. `allowAll().allowCredentials()` reflects
  the requesting origin rather than emitting the invalid `*` plus credentials
  combination.
- CORS headers are reapplied to [error responses](errors.md), so browser code
  can read a `401` or `404`.

## See also

- [Middleware](middleware.md) for how filters are ordered.
- [Security headers](security.md#security-headers), such as
  `Cross-Origin-Resource-Policy`.

---

← [Authentication](authentication.md) · [Docs index](README.md) · [Cookies](cookies.md) →
