# Changelog

All notable changes to this project will be documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- `ctx.stream(StreamWriter, contentType)` and `ctx.stream(InputStream,
  contentType)` send a chunked body written while it is produced, with
  `flush()` pushing data to the client as it happens. The writer runs after
  filters and exception mappers, not for `HEAD`; an `InputStream` is always
  closed. A writer that throws, or a client that goes away, closes the
  connection without the final chunk, so a cut-off body never looks complete
  ([#114](https://github.com/messeb/volt/issues/114)).

### Changed

- The documentation moved from one long README into 16 linked guides under
  [`docs/`](docs/README.md), one per topic, with a docs index and
  previous/next navigation. The README is now a landing page with a feature
  overview, a tour, install, the quick start, and a documentation map.
  `scripts/docs-check.sh` checks links, anchors, and the guide structure in CI
  ([#112](https://github.com/messeb/volt/issues/112)).

## [1.13.0] - 2026-12-07

### Added

- `compression()` also gzips static files and class path resources of the same
  compressible types and minimum size, streamed with bounded memory: a gzipped
  file has no `Content-Length`, `HEAD` gets the same headers as `GET`, `304`
  stays bodyless, and `Vary`, `no-transform`, an existing `Content-Encoding`,
  and strong `ETag`s are handled as for in-memory bodies
  ([#87](https://github.com/messeb/volt/issues/87)).

## [1.12.0] - 2026-12-07

### Added

- `Volt.trailingSlash(TrailingSlash)` handles `/users/` when only `/users` is
  registered: `REDIRECT` answers `308` to the path without the slash (query
  kept), `IGNORE` routes it as that path with filters seeing the same path.
  `STRICT` stays the default. Only one slash is removed, routes that match as
  is win, and a redirect to `//host` or `/\host` is never built
  ([#99](https://github.com/messeb/volt/issues/99)).

## [1.11.0] - 2026-12-06

### Added

- `Context.pathInt(name)` and `pathLong(name)` read typed path parameters, and
  `queryLong(name, fallback)` joins `queryInt`. A missing path parameter, a
  malformed value, or a value out of range is a `400` that names the parameter
  without echoing the value ([#94](https://github.com/messeb/volt/issues/94)).

### Fixed

- `queryInt` refuses non-ASCII digits such as `١٢`, which `Integer.parseInt`
  accepted, so each number has one spelling in a URL
  ([#94](https://github.com/messeb/volt/issues/94)).

## [1.10.0] - 2026-12-06

### Added

- `ctx.accepts(types...)` picks the response media type from the `Accept`
  header like Express's `req.accepts`: `q` weights (`q=0` refuses), `type/*`
  and `*/*` ranges with the most specific range deciding, invalid members
  skipped, and the first type when `Accept` is missing. It adds `Vary: Accept`.
  `NotAcceptable` is a `406` `HttpException` that carries `Vary: Accept`
  ([#88](https://github.com/messeb/volt/issues/88)).

## [1.9.0] - 2026-12-06

### Added

- `Volt.compression()` and `compression(minimumBytes)` gzip in-memory response
  bodies (text, JSON, XML, JavaScript, SVG; 1024 bytes or more by default) when
  `Accept-Encoding` accepts gzip, and add `Vary: Accept-Encoding`. The header is
  parsed strictly (`gzip;q=0` wins over `*`, malformed means identity);
  responses with `Content-Encoding` or `Cache-Control: no-transform`, empty
  bodies, and bodies gzip would not shrink are sent as they are, and a strong
  `ETag` becomes weak when the body is compressed. Off by default
  ([#82](https://github.com/messeb/volt/issues/82)).

## [1.8.0] - 2026-12-06

### Added

- `Context.attachment()` and `Context.attachment(filename)` set
  `Content-Disposition: attachment` so browsers download the response. File
  names keep only their last path segment, plain ASCII names are quoted, other
  names get an ASCII fallback and a UTF-8 `filename*`, and control characters,
  bidirectional controls, malformed UTF-16, blank names, `.`, `..`, and names
  over 255 UTF-8 bytes are refused
  ([#77](https://github.com/messeb/volt/issues/77)).

## [1.7.0] - 2026-12-06

### Added

- `Volt.etags()` adds a weak `ETag` (`W/"<length>-<hash>"`, from SHA-256 of the
  body) to `200` in-memory responses to `GET` and `HEAD`, and answers a matching
  `If-None-Match` with `304 Not Modified` and no body. A valid `ETag` set by the
  handler is kept and compared instead. Comparison is weak, `*` and lists are
  supported, and a malformed `If-None-Match` never matches. Off by default;
  static files, errors, and other methods are not changed.

## [1.6.0] - 2026-12-06

### Added

- Cookies: `Context.cookie(name)` and `cookies()` read request cookies;
  `cookie(name, value)`, `cookie(Cookie)`, and `clearCookie` set and delete
  them. The new `Cookie` class defaults to `Path=/`, `HttpOnly`, and
  `SameSite=Lax`, with `secure`, `maxAge`, `domain`, `path`, `httpOnly`, and
  `sameSite`. Names must be tokens and values cookie octets, so attributes
  cannot be injected; `SameSite=None` needs `Secure`, the `__Secure-` and
  `__Host-` prefixes are enforced, and error messages never contain the value.

## [1.5.0] - 2026-12-06

### Added

- `Volt.securityHeaders()` and `securityHeaders(SecurityHeaders)` add browser
  security headers to every response, including routing errors, `431`, mapped
  errors, `500`, static files, and `304`. The defaults are
  `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`,
  `Referrer-Policy: no-referrer`, `Cross-Origin-Opener-Policy: same-origin`, and
  `Cross-Origin-Resource-Policy: same-origin`. `SecurityHeaders` adds
  `contentSecurityPolicy`, `strictTransportSecurity`, `header`, and `without`.
  A response that sets one of the headers itself keeps its value.

## [1.4.0] - 2026-12-06

### Added

- `Volt.staticResources(prefix, root, options...)` and
  `staticResources(prefix, root, classLoader, options...)` serve class path
  resources below `root`, from directories and from inside jars, with the same
  headers, `304` handling, `index.html` for directories, and `404` rules as
  `staticFiles`. The class path root is refused as a root.

## [1.3.0] - 2026-12-06

### Added

- `Volt.requestIds()` and `Volt.requestIds(headerName)` give every request an
  ID: a single safe incoming `X-Request-Id` (1 to 128 characters from
  `A-Z a-z 0-9 - _ . : + / = @`) is kept, anything else is replaced by a random
  UUID. `Context.requestId()` exposes it, every response (errors included)
  sends it back in the same header, and the `requestLog()` line ends with
  `id=...`.

## [1.2.0] - 2026-12-06

### Added

- `Volt.staticFiles(prefix, directory, options...)` serves files from a
  directory for `GET` and `HEAD`, streams them, sets `Content-Type`,
  `X-Content-Type-Options: nosniff`, and `Last-Modified`, answers
  `If-Modified-Since` with `304`, and serves `index.html` for directories.
  Traversal in any encoding, dotfiles, and symbolic links that leave the
  directory answer `404`.

## [1.1.0] - 2026-12-06

### Added

- `Volt.requestLog()` logs one line per request (`GET /users/42 200 3 ms`)
  through the `System.Logger` named `net.messeb.volt.RequestLog`, and
  `Volt.requestLog(sink)` hands each `RequestLog` entry (method, path, status,
  duration) to application code. Entries are recorded after the response is
  written, so they cover routing errors, mapped errors, and requests rejected
  before middleware runs. They never contain query strings, headers, or client
  addresses, and paths stay percent-encoded.

## [1.0.1] - 2026-12-06

### Added

- `scripts/quickstart-check.sh` runs the README quick start, checks the
  documented responses, and times build to first authenticated `200`. CI runs
  it on every pull request in a clean container.
- The README quick start shows how to run the example from a clone, without a
  GitHub Packages token.
- Every GitHub Release carries `volt-X.Y.Z.jar` and its SHA-256 checksum.
  Release assets download without a token, and the README's "Without a token"
  section runs the quick start with the downloaded jar and `java`.

### Fixed

- Prepare Release no longer refuses to cut a release because of a leftover
  `release/X.Y.Z` branch whose `vX.Y.Z` tag already exists.
- `examples/QuickStart.java` now starts with `java examples/QuickStart.java`.
  The JDK source launcher ran the `Greeting` record, the first type in the
  file, and failed with "can't find main(String[]) method".
- The README quick start is now the tested example file, not a separate
  snippet.

## [1.0.0] - 2026-08-14

### Added

- JDK 21 virtual-thread HTTP server with fluent routing.
- Path, query, header, form, and bounded request-body handling.
- API key and bearer authentication route options.
- Middleware, CORS, exception mapping, JSON support, and graceful lifecycle.
- Socket-free `VoltTest` request client.

### Changed

- The branded public entry point is `Volt`, with `create()`, `create(int)`, and
  `port(int)` factories.

[Unreleased]: https://github.com/messeb/volt/compare/v1.13.0...HEAD
[1.13.0]: https://github.com/messeb/volt/compare/v1.12.0...v1.13.0
[1.12.0]: https://github.com/messeb/volt/compare/v1.11.0...v1.12.0
[1.11.0]: https://github.com/messeb/volt/compare/v1.10.0...v1.11.0
[1.10.0]: https://github.com/messeb/volt/compare/v1.9.0...v1.10.0
[1.9.0]: https://github.com/messeb/volt/compare/v1.8.0...v1.9.0
[1.8.0]: https://github.com/messeb/volt/compare/v1.7.0...v1.8.0
[1.7.0]: https://github.com/messeb/volt/compare/v1.6.0...v1.7.0
[1.6.0]: https://github.com/messeb/volt/compare/v1.5.0...v1.6.0
[1.5.0]: https://github.com/messeb/volt/compare/v1.4.0...v1.5.0
[1.4.0]: https://github.com/messeb/volt/compare/v1.3.0...v1.4.0
[1.3.0]: https://github.com/messeb/volt/compare/v1.2.0...v1.3.0
[1.2.0]: https://github.com/messeb/volt/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/messeb/volt/compare/v1.0.1...v1.1.0
[1.0.1]: https://github.com/messeb/volt/compare/v1.0.0...v1.0.1
[1.0.0]: https://github.com/messeb/volt/releases/tag/v1.0.0

