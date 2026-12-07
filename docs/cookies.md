# Cookies

[Docs](README.md) › **Cookies**

Read request cookies and set or clear response cookies, with `HttpOnly`,
`SameSite=Lax`, and `Path=/` by default.

```java
Volt.port(8080)
    .post("/login", ctx -> ctx
        .cookie(Cookie.of("session", newSessionId())
            .secure(true)
            .maxAge(Duration.ofHours(8)))
        .text("signed in"))
    .get("/me", ctx -> ctx.text(ctx.cookie("session")))
    .post("/logout", ctx -> ctx.clearCookie("session").empty());
```

## Reading

`ctx.cookie(name)` returns a request cookie (`null` if absent) and
`ctx.cookies()` all of them; values are returned as sent, without URL decoding.
Malformed pairs in the `Cookie` header are skipped, not turned into errors.

## Writing

`ctx.cookie(name, value)` and `ctx.cookie(Cookie)` add a `Set-Cookie` header.
Cookies are `HttpOnly`, `SameSite=Lax`, and `Path=/` unless you change that;
`Secure` is opt-in because plain-HTTP development servers would drop the
cookie, so turn it on behind TLS. `ctx.clearCookie(name)` deletes a cookie with
`Max-Age=0`; pass a `Cookie` with the same path and domain to clear one set
elsewhere.

## Validation

Names must be HTTP tokens and values RFC 6265 cookie characters (no spaces,
quotes, commas, semicolons, or backslashes), so a value cannot inject
attributes; encode other data, for example with Base64 URL encoding. Name and
value together are limited to 4096 bytes. `SameSite=None` needs `Secure`, and
the `__Secure-` and `__Host-` name prefix rules are enforced. Error messages
and `Cookie.toString()` name the cookie but never contain its value.

Cookies are not signed or encrypted: store an opaque session ID, not data you
trust. Like other headers, a cookie set before an exception is dropped from the
[error response](errors.md#what-an-error-response-keeps).

## See also

- [Authentication](authentication.md) for API keys and bearer tokens.
- [Security](security.md) for the other defaults.

---

← [CORS](cors.md) · [Docs index](README.md) · [Static files](static-files.md) →
