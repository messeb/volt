# Security

[Docs](README.md) › **Security**

What Volt does for you, what it leaves to you, and the security headers
switch.

## Defaults at a glance

| Area | What Volt does | Guide |
| --- | --- | --- |
| Request size | 1 MiB body limit (`413`), header count and size limits (`431`) | [Routing](routing.md#limits) |
| Input | Typed numbers and required values answer `400`; strict JSON and form parsing | [Routing](routing.md#request-data), [JSON](json.md) |
| Errors | Unmapped exceptions are a generic `500`; details are logged, never sent | [Errors](errors.md) |
| Credentials | Never in auth errors, request logs, or debug strings; `constantTimeEquals` and `mask` helpers | [Authentication](authentication.md) |
| Logs | No query strings, headers, or client IPs; percent-encoded paths | [Observability](observability.md) |
| Cookies | `HttpOnly`, `SameSite=Lax`, `Path=/`; attribute injection refused | [Cookies](cookies.md) |
| Files | Traversal, dotfiles, and symlink escapes answer `404`; no listings | [Static files](static-files.md) |
| Downloads | File names reduced to their last segment; control and bidi characters refused | [Responses](responses.md#downloads) |
| Headers | Names and values validated, so no header injection | [Responses](responses.md) |
| Redirects | Trailing-slash redirects never point to another host | [Routing](routing.md#trailing-slashes) |
| Compression | `no-transform` opt-out for BREACH-sensitive pages | [Compression](compression.md#opting-out) |

Still yours: TLS (terminate it at a proxy), rate limiting, request-line and
URI limits at the edge, key rotation and storage, and authorization beyond
"has a valid key". See [Current scope](../README.md#-current-scope).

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

## Reporting a vulnerability

Report vulnerabilities privately as described in
[SECURITY.md](../SECURITY.md).

## See also

- [CORS](cors.md): CORS headers are not authorization.
- [Authentication](authentication.md).

---

← [Observability](observability.md) · [Docs index](README.md) · [Testing](testing.md) →
