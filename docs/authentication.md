# Authentication

[Docs](README.md) › **Authentication**

Authentication is a route option: set an app-wide default, then override it
per route. No configuration files, no annotations.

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

| App-wide default | Per route | Reads the credential from |
| --- | --- | --- |
| `apiKey(validator)` | `Auth.apiKey(validator)` | the `X-Api-Key` header |
| `apiKey(header, validator)` | `Auth.apiKey(header, validator)` | a header you name |
| `bearerAuth(validator)` | `Auth.bearer(validator)` | `Authorization: Bearer <token>` |
| `apiKeyQuery(param, validator)` | `Auth.query(param, validator)` | a query parameter |
| | `Auth.none()` | nothing: the route is public |

A route option replaces the app-wide default, so `Auth.none()` opens one route
and `Auth.bearer(...)` asks one route for a different credential. The
validator is a `Predicate<String>`: look the key up in your store, compare it
with `Auth.constantTimeEquals`, or call your identity provider. A valid
credential is available to the handler as `ctx.attribute("apiKey")`.

## Failures

Failed authentication returns `401` with a `WWW-Authenticate` challenge and a
safe JSON error, without invoking the route. Volt's built-in auth failures and
debug descriptions do not include key values. Applications and validators must
avoid putting keys in exception messages or logs; `Auth.mask(key)` is available
for application debug messages.

## Recommendations

- Prefer a header or bearer credential in production: query-string keys can
  leak through browser history, access logs, and proxy telemetry.
- `constantTimeEquals` avoids early-exit equality checks by comparing hashes,
  but hashing work still scales with input length; enforce a reasonable
  credential-length limit.
- Applications remain responsible for rotation, hashed-at-rest key storage
  where applicable, and avoiding logs of the raw `apiKey` attribute.
- [Static files](static-files.md) are ordinary routes: with an app-wide
  default they need the key too, unless you pass `Auth.none()`.

## See also

- [Middleware](middleware.md#route-options) for writing your own route options.
- [Cookies](cookies.md) for session cookies with safe defaults.
- [Security](security.md) for an overview of Volt's defaults.

---

← [Errors](errors.md) · [Docs index](README.md) · [CORS](cors.md) →
