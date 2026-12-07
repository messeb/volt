# Volt growth strategy

Status: draft, researched 2026-12-06, progress updated 2026-12-07. Owner:
maintainer. Scope: how Volt can
grow as a small Java HTTP framework for developers and AI coding agents, with
notes on Domain-Driven Design use.

Read this first if you are a developer deciding whether to use Volt, an AI
agent generating code for Volt, or a maintainer choosing what to work on next.

## Progress

Most recent first. Each entry says what changed and what it taught.

### 2026-12-07: streamed responses (growth loop, twelfth run)

Issue [#114](https://github.com/messeb/volt/issues/114). Twelfth pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only docs commits
since `v1.13.0`).

- **Research (read 2026-12-07, search results unless linked).**
  - Javalin 7 writes a string or an `InputStream` with `ctx.result(...)` and
    has `ctx.writeSeekableStream(...)` for audio and video
    ([7.0.0 notes](https://javalin.io/news/javalin-7.0.0-stable.html),
    [5.x docs](https://javalin.io/archive/docs/v5.6.X.html)); a reported issue
    says a video served with `ctx.result(InputStream)` stopped early in ffplay
    (*unverified*, third-party mirror).
  - Javalin `app.sse(path, client -> ...)` with `SseClient`, `onClose`, and
    `keepAlive()` ([6.1.1 Javadoc](https://javadoc.io/static/io.javalin/javalin/6.1.1/io/javalin/http/sse/SseClient.html));
    Jooby has `ServerSentEmitter` and `ctx.upgrade(...)`
    ([3.0.9 Javadoc](https://javadoc.io/static/io.jooby/jooby/3.0.9/io.jooby/io/jooby/ServerSentEmitter.html)).
  - Express request timeouts are the `connect-timeout` middleware, which its
    own docs advise against as top-level middleware
    ([Express timeout](https://expressjs.com/en/resources/middleware/timeout)).
  - Express `res.sendFile` defaults could not be read from a primary source;
    `serve-static` 2.x changed the `dotfiles` default to `ignore` (npm README
    mirrors, *unverified*).
  - Found by experiment, not the web: when a JDK `HttpServer` handler throws
    after sending chunked headers without closing the exchange, the server
    drops the connection without the final `0` chunk; closing the exchange
    instead ends the body normally, so a failed stream would look complete.
- **ICE.** Streamed responses rescored 5 x 7 x 6 = **210** (Javalin and
  Express confirm the shape, it unblocks server-sent events, and the streamed
  file path from 1.13.0 already showed how to commit a body of unknown length);
  health check 162; request timeouts 4 x 5 x 5 = 100 (new idea 30; a handler
  on a virtual thread cannot be stopped safely, so it would only answer
  early); server-sent events 125 until streams exist; multipart uploads 108.
  Rate limiting and trusted-proxy addresses still **need maintainer**; the
  docs ideas (3, 4) were skipped because the run asked for a feature.
  Streaming won because it closes a real gap (every body had to fit in memory)
  and is the base for idea 16; the health check stays the runner-up and is
  still one route in Volt.
- **Shipped.** `ctx.stream(StreamWriter, contentType)` and
  `ctx.stream(InputStream, contentType)`: the writer runs once after filters
  and exception mappers, the body is chunked, and `flush()` pushes data out.
  `HEAD` skips the writer, `etags()` and `compression()` skip the body, an
  `InputStream` is always closed (also when a mapper replaces the response),
  and a status without a body is refused before or after. A writer that
  throws, or a client that leaves, drops the connection without the final
  chunk, logged at `WARNING` (`DEBUG` for a disconnect); nothing reaches the
  client. `stop()` cuts open streams off.
- **What it taught.** The mutation check (abort that closes the exchange,
  reset that leaks the stream, the ETag guard, the status guard, writes after
  the writer returns) turned the matching tests red. The compression guard did
  not: an empty in-memory body already returned early, so it stays as
  defence in depth. Two real-socket tests first took five seconds each because
  `close()` waits out its grace period while a keep-alive connection is open;
  `stop()` in the test fixes that. Static files and resources still end a
  failed chunked body normally; the same abort could apply there (follow-up).
- **Version.** New public API, backward compatible: minor, 1.14.0.
- **Next.** Server-sent events on top of `ctx.stream` (idea 16: event
  formatting, keep-alive comments, `Last-Event-ID`), or the health check
  (162).

### 2026-12-07: documentation split into guides (maintainer request)

Issue [#112](https://github.com/messeb/volt/issues/112), requested by the
maintainer. The README had grown to about 700 lines, one section per shipped
feature. It is now a landing page (banner, hello world, feature grid with
links, a one-chain tour, install, the CI-checked quick start, "Why Volt", a
documentation map, current scope), and 16 guides under `docs/` carry the
details, each with a breadcrumb, an example first, "See also", and
previous/next links. `scripts/docs-check.sh` runs in CI and fails on broken
links or anchors and on guides missing from the index. `CLAUDE.md` and the
`growth-loop` skill now send new features to the matching guide instead of a
new README section.

- **Why it matters.** Section 9 (activation) and idea 3 (a consolidated,
  verified README) both depend on a README a newcomer can scan in a minute;
  the guides also give agents one stable page per topic to read.
- **What it taught.** The README carries two machine-checked contracts (the
  quick-start markers and the release-stamped versions), so install and quick
  start must stay in it; guides avoid version numbers. One stale claim
  surfaced while moving text: `stop()` has no grace period, only `close()`
  waits five seconds.
- **Version.** Docs and CI only; no release.
- **Next.** Idea 4 (`llms.txt` and a user `SKILL.md`) can now point at one
  guide per topic.

### 2026-12-07: compression for static files and class path resources (maintainer issue)

Issue [#87](https://github.com/messeb/volt/issues/87), opened by the
maintainer as the second slice of #82 (section 11, idea 25), and implemented
on request rather than picked by an ICE pass.

- **Shipped.** `compression()` now also gzips `staticFiles` and
  `staticResources` responses of the same compressible types and minimum size.
  The body is gzipped while it streams (a 64 KiB buffer and one `Deflater`), so
  large bundles are never buffered; a gzipped file has no `Content-Length`,
  `HEAD` answers with the same headers as `GET`, and `304` stays bodyless.
  `Vary: Accept-Encoding`, `no-transform`, an existing `Content-Encoding`, and
  strong `ETag`s are handled as for in-memory bodies. Traversal, dotfile, and
  symlink protections are unchanged.
- **What it taught.** The size check has to wait until the file or resource is
  opened, so eligibility is decided in two steps: headers when the response is
  chosen, length at commit. Streaming cannot compare the gzip size first, so a
  text file that does not compress can grow by a few bytes; that is
  documented, not hidden. The mutation check (minimum off, `finish()` off,
  eligibility off) turned the matching tests red.
- **Version.** The issue proposed a patch; the maintainer asked for 1.13.0, a
  minor, because the default behaviour of an existing option changes for
  static assets.
- **Released.** [v1.13.0](https://github.com/messeb/volt/releases/tag/v1.13.0)
  on 2026-12-07: feature PR [#108](https://github.com/messeb/volt/pull/108)
  squash-merged, Prepare Release and Release started with
  `repository_dispatch`, back-merge [#109](https://github.com/messeb/volt/pull/109)
  (versions only) merged with a merge commit, and `v1.13.0` is reachable from
  `main`. Verified as a stranger: the jar (138,256 bytes) and `.sha256`
  downloaded without credentials, `sha256sum -c` passed, and a source-launcher
  program run against the release jar over a real socket got a 105,000-byte
  `app.js` as 315 gzip bytes with `Vary: Accept-Encoding` that decompressed to
  the original, and the identity response with `Content-Length: 105000`
  without `Accept-Encoding`.
- **Release friction.** None. This was the first release after the Maven
  cache fix ([#107](https://github.com/messeb/volt/pull/107)): the
  `release/1.13.0` build logged `Cache restored from key: maven-…` through the
  `restore-keys` fallback instead of `maven cache is not found`, and every job
  passed on the first run.
- **Metric baseline (read 2026-12-07).** Jar `download_count`: v1.13.0 0
  (read right after the agent's own download; the counter lags), v1.12.0 3 (0 at the last reading),
  v1.11.0 2. The rise on 1.12.0 matches the agent's own verification download.
- **Next.** Health check (162) or the docs track (ideas 3 and 4); a streamed
  response API (idea 29) would unblock server-sent events.

### 2026-12-07: trailing slash handling (growth loop, eleventh run)

Issue [#99](https://github.com/messeb/volt/issues/99). Eleventh pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only the docs commit
recording 1.11.0 since `v1.11.0`).

- **Research (read 2026-12-07, search results unless linked).**
  - Express routers are not strict by default: `/foo` and `/foo/` are the same
    route unless `strict: true` ([Express router API](https://expressjs.com/de/api/router)).
  - Javalin has `ignoreTrailingSlashes` in its routing config
    ([RouterConfig Javadoc](https://javadoc.io/static/io.javalin/javalin/6.0.0-beta.1/io/javalin/config/RouterConfig.html));
    the 7.x default is *unverified*.
  - Ktor treats `/test` and `/test/` as different routes and ships an
    `IgnoreTrailingSlash` plugin (community sources; the ktor.io page was not
    found, so *unverified* in detail).
  - Spring Framework 6.0 deprecated trailing slash matching and turned it off;
    6.2 added `UrlHandlerFilter`, which can redirect to the path without the
    slash ([6.2.0-M2 post](https://spring.io/blog/2024/05/16/spring-framework-6-2-0-m2-available-now)).
    Spring's advisories on trailing slashes and request matchers
    ([CVE-2026-59414](https://spring.io/security/CVE-2026-59414)) show the
    risk: a filter and a route that disagree on the path let a request through
    unguarded.
  - Jooby: no trailing slash option confirmed (*unverified*). Reitit and
    Akka/Pekko HTTP offer a redirect handler or directive.
  - Found in the code, not the web: with `/users` and `/users/{id}`
    registered, `/users/` ran the `{id}` handler with an empty `id`.
- **ICE.** Trailing slash handling 4 x 7 x 8 = **224** (every reviewed
  framework addresses it, and the empty-parameter match is a real bug class);
  health check 162; server-sent events 125 (needs streamed responses);
  static-file compression 120; multipart uploads 108. Rate limiting and
  trusted-proxy addresses still **need maintainer**; the docs ideas (3, 4) were
  skipped again because the run asked for a feature. Trailing slashes won
  because they make the Express-like claim true for a paper cut every new user
  hits, in one small run; the health check stays the runner-up and is still
  one route in Volt.
- **Shipped.** `Volt.trailingSlash(TrailingSlash)` with `STRICT` (default,
  unchanged), `REDIRECT` (`308` to the path without one slash, query kept,
  after before filters so CORS headers reach it, no handler runs), and `IGNORE`
  (the canonical path is resolved before filters, so `before("/admin", ...)`
  also guards `/admin/`). A route that matches as is wins; outside `STRICT` a
  parameter never binds the empty segment after the slash; a target starting
  with `//` or `/\` is never built.
- **What it taught.** The JDK `HttpServer` parses a request target of
  `//evil.example/` as an authority plus `/`, so the open-redirect case cannot
  be reached over a socket today; the guard is defence in depth, and only the
  unit test on `RequestPath` turned red when it was removed. The mutation check
  (IGNORE rewrite off, empty-parameter rule off, host guard off) turned the
  matching tests red each time.
- **Version.** New public API, backward compatible: minor, 1.12.0.
- **Released.** [v1.12.0](https://github.com/messeb/volt/releases/tag/v1.12.0)
  on 2026-12-07: feature PR [#100](https://github.com/messeb/volt/pull/100)
  squash-merged, Prepare Release and Release started with
  `repository_dispatch`, back-merge [#102](https://github.com/messeb/volt/pull/102)
  (versions only) merged with a merge commit, and `v1.12.0` is reachable from
  `main`. Verified as a stranger: the jar (137,757 bytes) and `.sha256`
  downloaded without credentials, `sha256sum -c` passed, and a source-launcher
  program run against the release jar over a real socket got `308` with
  `Location: /users?p=2` for `/users/?p=2` in `REDIRECT`, `200 list` for
  `/users/` in `IGNORE` (with `/users/{id}` also registered), and `404` in the
  default `STRICT`.
- **Release friction.** The first in eleven runs that needed a human. The
  push to `release/1.12.0` failed "Build and test" with Maven Central
  `429 Too Many Requests`, so `1.12.0-rc` was not published; the scheduled run
  stopped and opened [#101](https://github.com/messeb/volt/issues/101), the
  maintainer re-ran the job, and the release finished in a follow-up. Root
  cause: `setup-java` `cache: maven` keys on the `pom.xml` hash with no
  fallback, and Prepare Release changes the version in `pom.xml`, so every
  release branch starts with an empty Maven cache and downloads every plugin
  from Central. Candidate fix (not done, CI change for the maintainer): an
  `actions/cache` step with `restore-keys` so a miss restores `main`'s cache,
  plus resolver retries.
- **Metric baseline (read 2026-12-07).** Jar `download_count`: v1.12.0 0 (read
  right after the agent's own download; the counter lags), v1.11.0 2, v1.10.0
  2. No sign of external use yet.
- **Next.** Fix the release-branch Maven cache so a 429 does not stop an
  unattended release. Then health check (162) or the docs track (ideas 3 and 4). A streamed
  response API (`ctx.stream`, new idea 29) would unblock server-sent events and
  static-file compression.

### 2026-12-06: typed path parameters (growth loop, tenth run)

Issue [#94](https://github.com/messeb/volt/issues/94). Tenth pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only the docs commit
recording 1.10.0 since `v1.10.0`).

- **Research (read 2026-12-06).** `javalin.io` does not resolve from the agent
  session's network, so Javalin claims rest on earlier entries; search results
  only otherwise:
  - Jooby reads typed path variables with `ctx.path("id").intValue()` and
    offers a regex route `/user/{id:[0-9]+}` as a guard
    ([jooby.io](https://jooby.io)); what a failed conversion answers is
    *unverified*.
  - Javalin `pathParamAsClass`/`queryParamAsClass` with `check(...)` and
    `ValidationException`
    ([5.0 notes](https://javalin.io/news/javalin-5.0.0-stable.html), read in the
    ninth run); the default status in 7.x is *unverified*.
  - JAX-RS answers `400` when a path template variable cannot be converted;
    a Quarkus user reports `404` for query conversion failures (secondary
    sources in search snippets, *unverified*).
  - Helidon SE 4 server-sent events: `SseSink` from `helidon-webserver-sse`,
    one virtual thread per HTTP/1.1 request
    ([Helidon SSE](https://helidon.io/docs/v4/se/sse),
    [InfoQ](https://www.infoq.com/articles/helidon-4-adopts-virtual-threads)).
  - Found in the code, not the web: `Integer.parseInt` accepts non-ASCII
    digits (`"١٢"` is `12`), so `queryInt` let two URLs name one number.
- **ICE.** Typed path parameters rescored 3 x 7 x 9 = **189** (Jooby confirms
  the pattern, and the hand-written `parseInt` in a handler is a `500` today);
  health check 162; server-sent events 125 (Helidon confirms the demand, but it
  needs a streamed response API first); static-file compression 120; multipart
  uploads 108. Rate limiting and trusted-proxy addresses still **need
  maintainer**. The docs ideas (3: 405, 4: 384) were skipped again because the
  run asked for a feature. Typed parameters won because they make "validate
  input at the boundary, explicit errors" true for the most common route shape
  (`/things/{id}`) in one small run; the health check was the runner-up and is
  still one route in Volt.
- **Shipped.** `ctx.pathInt(name)`, `ctx.pathLong(name)`, and
  `ctx.queryLong(name, fallback)`. One strict parser behind all integer helpers:
  optional `+` or `-`, then ASCII `0-9`, range-checked (no wrap). Missing path
  parameter, malformed, or out of range is a `400` naming the parameter, never
  the value. `queryInt` moved to the same parser, so it now refuses non-ASCII
  digits (a `Fixed` entry in the changelog).
- **What it taught.** The JDK number parsers are locale-agnostic but not
  ASCII-only; any helper that turns URL text into numbers needs its own digit
  check. The mutation check (digit check off, range check off) turned the
  non-ASCII and overflow tests red.
- **Version.** New public API, backward compatible: minor, 1.11.0.
- **Released.** [v1.11.0](https://github.com/messeb/volt/releases/tag/v1.11.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#95](https://github.com/messeb/volt/pull/95) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#96](https://github.com/messeb/volt/pull/96) (versions only) merged with a
  merge commit, and `v1.11.0` is reachable from `main`. Verified as a stranger:
  the jar (135,927 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a source-launcher program run against the release
  jar over a real socket got `200 42` for `/orders/42`, a `400` naming `id` for
  `abc`, for `9223372036854775808`, and for Arabic-Indic digits, and
  `queryLong` returned its fallback and `5000000000`.
- **Release friction.** None in the pipeline: every job on PR #95, on the
  `release/1.11.0` push, and on back-merge PR #96 passed on the first run. The
  agent's own wait loop mis-read a `404` body as a branch SHA once; checking
  the run list directly fixed it.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.11.0 0 (read
  right after the agent's own download; the counter lags), v1.10.0 2 (0 at the
  last reading), v1.9.0 2. The rises still match the agents' own verification
  downloads; no sign of external use yet.
- **Next.** The docs track (ideas 3 and 4) is overdue for a tenth run.
  Feature candidates: health check (162), server-sent events (125, needs a
  streamed response first), static-file compression (120), multipart uploads
  (108); rate limiting and trusted-proxy addresses wait for the maintainer.

### 2026-12-06: content negotiation with `ctx.accepts` (growth loop, ninth run)

Issue [#88](https://github.com/messeb/volt/issues/88). Ninth pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only the docs commit
recording 1.9.0 since `v1.9.0`).

- **Research (read 2026-12-06).** Search results only; no primary page was
  fetched, so the claims rest on snippets unless marked:
  - Express: `res.format()` negotiates on `Accept` by quality and accepts MIME
    types or short names
    ([Express 3 doc source](https://github.com/expressjs/expressjs.com/blob/683fbc458aa2d97b12a5760a406f38258a0fcce0/3x/en/api/res-format.jade));
    `req.accepts()` is built on the `accepts` package, which returns types in
    the client's preference order
    ([`accepts` README copy](https://chromium.googlesource.com/devtools/devtools-frontend/+/6c8a2e57677ec62452d239705137ef0e4ab9de3e/node_modules/accepts/));
    the current Express 5 page is *unverified*.
  - Javalin: the docs list 7.2.4 on Java 17+ and Jetty 12+; its AI coding page
    lists bundled CORS and route-overview plugins but no health check
    ([docs](https://javalin.io/documentation), [AI page](https://javalin.io/ai));
    a health plugin's absence stays *unverified*. Helidon SE 4 has a health
    guide ([Helidon](https://helidon.io/docs/v4/se/guides/health.html)),
    Quarkus has SmallRye Health, and Micronaut a health endpoint.
  - Javalin validation: `queryParamAsClass(...).check(...).get()` throws
    `ValidationException`
    ([5.0 notes](https://javalin.io/news/javalin-5.0.0-stable.html)); whether
    it maps to `400` by default in 6.x is *unverified*. Volt's `queryInt` and
    `queryBool` already answer `400` for malformed values.
  - Javalin server-sent events: `SseClient` with `keepAlive()` and
    `terminated()`
    ([6.1.1 Javadoc](https://javadoc.io/static/io.javalin/javalin/6.1.1/io/javalin/http/sse/SseClient.html)).
  - Express `trust proxy`: `req.ip` from `X-Forwarded-For`, and the guide warns
    that the last trusted proxy must overwrite the header or clients can spoof
    it ([Express guide](https://expressjs.com/en/guide/behind-proxies.html)).
  - Ktor server request timeouts: none found; its `HttpTimeout` is a client
    plugin ([Ktor](https://ktor.io/docs/client-timeout.html)).
- **ICE.** Content negotiation rescored 4 x 7 x 8 = **224** (an Express
  built-in on both request and response side, and the strict header parser
  from compression made it cheap); health check 162; server-sent events 125;
  static-file compression 120; multipart uploads 108; trusted-proxy client
  address (new, idea 26) 4 x 5 x 6 = 120 but **needs maintainer** (client IPs
  are personal data, section 12, and spoofing is the default failure); typed
  path parameters (new, idea 27) 3 x 6 x 9 = 162. Rate limiting still **needs
  maintainer**. The docs ideas (3: 405, 4: 384) were skipped again because the
  run asked for a feature. Content negotiation won because it makes the
  Express-like claim more literal, it fixes a common bug (hand-written
  `header("Accept").contains("json")` ignores `q=0` and forgets `Vary`), and it
  fits one run. The health check was the runner-up: in Volt it is still one
  route, and no Express built-in backs it.
- **Shipped.** `ctx.accepts(types...)` returns the preferred offer exactly as
  passed, or `null`; no `Accept` means the first offer. The RFC 9110 section
  12.5.1 rules: `q` weights with `q=0` refusing, `type/*` and `*/*`, the most
  specific matching range setting each offer's weight, and ties broken by
  weight, specificity, position in `Accept`, then offer order (as Express's
  `negotiator` does). Invalid members are skipped, ranges with media type
  parameters match no plain offer, and parameters after `q` are accept
  extensions. Offers must be concrete `type/subtype` tokens. `accepts` adds
  `Vary: Accept` once; `NotAcceptable` is a `406` carrying `Vary: Accept`,
  because error responses start with fresh headers. The qvalue and token
  helpers moved from `Compression` to the new `ContentNegotiation` class, so
  both parsers share them.
- **What it taught.** `Vary` matters on both paths: the handler's headers are
  dropped when it throws, so the `406` needs its own `Vary`, which is why it is
  a class and not a documented `HttpException(406, ...)`. Quoted strings in
  parameters can hold commas, so splitting `Accept` on `,` (as `varyCovers`
  does for `Vary`) would be wrong here. The mutation check (Vary, `q=0`,
  specificity, parameters, position, `null`) turned tests red each time.
- **Version.** New public API, backward compatible: minor, 1.10.0.
- **Released.** [v1.10.0](https://github.com/messeb/volt/releases/tag/v1.10.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#89](https://github.com/messeb/volt/pull/89) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#90](https://github.com/messeb/volt/pull/90) (versions only) merged with a
  merge commit, and `v1.10.0` is reachable from `main`. Verified as a stranger:
  the jar (135,450 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a source-launcher program run against the release
  jar over a real socket got HTML for a browser `Accept`, JSON for
  `application/json`, and `406` with `Vary: Accept` and no echoed header for
  `image/png` and for `text/*, text/html;q=0`.
- **Release friction.** None: every job on PR #89, on the `release/1.10.0`
  push, and on back-merge PR #90 passed on the first run.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.10.0 0 (read
  right after the agent's own download; the counter lags), v1.9.0 2 (0 at the
  last reading), v1.8.0 2. The rises still match the agents' own verification
  downloads; no sign of external use yet.
- **Next.** The docs track (ideas 3 and 4) is overdue for a ninth run.
  Feature candidates: health check (162), typed path parameters (162),
  server-sent events (125), static-file compression (120), multipart uploads
  (108); rate limiting and trusted-proxy addresses wait for the maintainer.

### 2026-12-06: gzip response compression (growth loop, eighth run)

Issue [#82](https://github.com/messeb/volt/issues/82). Eighth pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only the docs commit
recording 1.8.0 since `v1.8.0`).

- **Research (read 2026-12-06).** Search results only; no primary page was
  fetched, so the claims rest on snippets of official docs unless marked:
  - Express: the `compression` middleware has a 1 KB default `threshold`, a
    `filter` option, and never compresses a response whose `Cache-Control`
    holds `no-transform`
    ([Express docs](https://expressjs.com/en/resources/middleware/compression)).
  - Ktor: the `Compression` plugin compresses by default once installed, with
    `minimumSize`, `matchContentType`, and `excludeContentType`, and only when
    the client sends `Accept-Encoding`
    ([Ktor 3.6.2 docs](https://ktor.io/docs/server-compression.html)).
  - Jooby: `ServerOptions.setCompressionLevel` replaced the deprecated
    `setGzip` ([2.14.1 Javadoc](https://javadoc.io/static/io.jooby/jooby/2.14.1/io/jooby/class-use/ServerOptions.html));
    the 4.x API is *unverified*.
  - Helidon 4: a `content-encoding` server option; a 4.0.x fix stopped
    encoding empty entities because a gzip header on a `204` broke clients
    ([PR #9000](https://github.com/helidon-io/helidon/pull/9000), title from the
    search snippet).
  - Javalin: `CompressionStrategy` (see the seventh run). No Javalin health
    plugin was found (*unverified* absence); Javalin 7 (2026-02-22) keeps
    server-sent events as `config.routes.sse`
    ([Javalin 7](https://javalin.io/news/javalin-7.0.0-stable.html)).
- **ICE.** Compression rescored 5 x 8 x 7 = **280** (five frameworks now
  confirm it; the buffered body made it a small change); health check 162;
  content negotiation 126; server-sent events 125; multipart uploads 108;
  static-file compression (new, idea 25) 4 x 6 x 5 = 120; rate limiting still
  **needs maintainer**. The docs ideas (3: 405, 4: 384) were skipped again
  because the run asked for a feature. Compression won because it was the
  runner-up four times, it is one call, and every reviewed competitor has it;
  the health check, the next feature, is one route in Volt already.
- **Shipped.** `Volt.compression()` (1024-byte minimum, as in Express) and
  `compression(minimumBytes)`, off by default. In-memory bodies of
  compressible types (`text/*`, JSON and `+json`, XML and `+xml`, JavaScript,
  SVG) are gzipped with `java.util.zip` when `Accept-Encoding` accepts gzip.
  The header parser is strict per RFC 9110 section 12.5.3 (`gzip;q=0` beats
  `*`, a malformed field means identity). `Vary: Accept-Encoding` is added
  whenever the response could have been compressed. `Content-Encoding` or
  `Cache-Control: no-transform` from the handler, empty bodies, and bodies gzip
  does not shrink are sent as they are; a strong `ETag` becomes weak when the
  body is compressed, as nginx does. Static files and class path resources
  are not compressed in this slice.
- **What it taught.** Compression has to run after the ETag step: a `304` has
  no body to encode, and the tag must describe the uncompressed body so that
  either encoding revalidates. BREACH is the real risk of the feature, so the
  per-response opt-out reuses the standard `no-transform` directive instead of
  a new method. The mutation check (Vary, `q=0`, `no-transform`, the
  "not smaller" check, ETag weakening, the minimum) turned tests red each time.
- **Version.** New public API, backward compatible: minor, 1.9.0.
- **Released.** [v1.9.0](https://github.com/messeb/volt/releases/tag/v1.9.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#83](https://github.com/messeb/volt/pull/83) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#84](https://github.com/messeb/volt/pull/84) (versions only) merged with a
  merge commit, and `v1.9.0` is reachable from `main`. Verified as a stranger:
  the jar (129,703 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a source-launcher program run against the release
  jar over a real socket got `200` with `Content-Encoding: gzip` and
  `Vary: Accept-Encoding`, a 5,004-byte JSON body sent as 55 bytes that
  decoded exactly, and an identity body for `Accept-Encoding: gzip;q=0, *`.
- **Release friction.** None: every job on PR #83, on the `release/1.9.0`
  push, and on back-merge PR #84 passed on the first run.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.9.0 0 (read
  right after the agent's own download; the counter lags), v1.8.0 2 (0 at the
  last reading), v1.7.0 2. The rises still match the agents' own verification
  downloads; no sign of external use yet.
- **Next.** The docs track (ideas 3 and 4) is overdue for an eighth run.
  Feature candidates: health check (162), content negotiation (126),
  server-sent events (125), static-file compression (120), multipart uploads
  (108); rate limiting still waits for section 15, question 9.

### 2026-12-06: safe download headers (growth loop, seventh run)

Issue [#77](https://github.com/messeb/volt/issues/77). Seventh pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only the docs commit
recording 1.7.0 since `v1.7.0`).

- **Research (read 2026-12-06).** Search results only; no primary page was
  fetched, so the claims rest on snippets of the official docs:
  - Express: `res.attachment([filename])` sets `Content-Disposition:
    attachment` and, with a name, `filename=` and a `Content-Type` from the
    extension; `res.download(path)` sends a file the same way. Names outside
    ASCII get an ASCII fallback plus an RFC 5987 `filename*` through the
    `content-disposition` package
    ([Express 4 API](https://expressjs.com/en/4x/api/response); the
    non-ASCII behaviour comes from a third-party port's docs, *unverified* for
    Express itself).
  - Express: `res.format()` and `req.accepts()` negotiate on `Accept`
    ([Express 3 doc source](https://github.com/expressjs/expressjs.com/blob/683fbc458aa2d97b12a5760a406f38258a0fcce0/3x/en/api/res-format.jade);
    current versions *unverified*).
  - Javalin: built-in Brotli and gzip compression through `CompressionStrategy`
    with a `minSizeForCompression` threshold of 1500 bytes, "the size of a
    packet"
    ([5.6.0 Javadoc](https://javadoc.io/static/io.javalin/javalin/5.6.0/io/javalin/compression/CompressionStrategy.html)).
    Express needs the separate `compression` middleware.
  - Javalin request timeouts and graceful shutdown: nothing current found
    (*unverified*); Volt already has `stop(Duration)`.
  - Volt had no download helper: handlers wrote `Content-Disposition` by hand,
    where a quote or `;` in a stored name adds parameters and a non-ASCII name
    is usually mis-encoded.
- **ICE.** Attachments 4 x 7 x 9 = **252**; compression rescored 5 x 7 x 7 =
  245 (Javalin has it built in, and the buffered body that ETags use makes it
  easier); content negotiation (`req.accepts`, `res.format`) 3 x 6 x 7 = 126;
  health check 162; server-sent events 125; multipart uploads 108; rate
  limiting still **needs maintainer**. The docs ideas (3: 405, 4: 384) were
  skipped again because the run asked for a feature. Attachments won narrowly:
  they are an Express built-in, internal tools export CSV and reports all the
  time, and the safe encoding is exactly the "secure defaults" claim, in a
  change small enough to finish and release in one run. Compression was the
  runner-up for the fourth time; it has the BREACH caveat and a proxy usually
  does it.
- **Shipped.** `ctx.attachment()` and `ctx.attachment(filename)`. The name keeps
  only its last `/` or `\` segment; printable ASCII without `"`, `\`, or `%`
  is quoted as `filename="..."`; any other name gets an ASCII fallback (`_` for
  each other character) plus a UTF-8 `filename*`. Control characters (C0, DEL,
  C1), bidirectional controls such as U+202E (which can disguise `.exe` as
  `.txt`), malformed UTF-16, blank names, `.`, `..`, and names over 255 UTF-8
  bytes throw `IllegalArgumentException`. Unlike Express, `Content-Type` is not
  derived from the extension; the response keeps the type it sets.
- **What it taught.** Express's quoted-string escaping (`\"`) is valid but
  handled inconsistently by browsers, and RFC 6266 advises against `%` in the
  plain `filename`; replacing those characters in the fallback and putting the
  real name in `filename*` avoids both questions. The mutation check (control
  characters, quote replacement, basename, bidi) turned each relevant test red.
- **Version.** New public API, backward compatible: minor, 1.8.0.
- **Released.** [v1.8.0](https://github.com/messeb/volt/releases/tag/v1.8.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#78](https://github.com/messeb/volt/pull/78) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#79](https://github.com/messeb/volt/pull/79) (versions only) merged with a
  merge commit, and `v1.8.0` is reachable from `main`. Verified as a stranger:
  the jar (125,540 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a source-launcher program run against the release
  jar over a real socket got `200` with `attachment; filename="Bericht
  M_rz.csv"; filename*=UTF-8''Bericht%20M%C3%A4rz.csv` for the name
  `../x/Bericht März.csv`, and `500` with the generic error body and no
  `Content-Disposition` for `invoice\u202Etxt.exe`.
- **Release friction.** None: every job on PR #78, on the `release/1.8.0`
  push, and on back-merge PR #79 passed on the first run.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.8.0 0 (read
  right after the agent's own download; the counter lags), v1.7.0 2 (0 at the
  last reading), v1.6.0 2. The rises still match the agents' own verification
  downloads; no sign of external use yet.
- **Next.** Compression (245) is now the top feature candidate; the docs track
  (ideas 3 and 4) is overdue for a seventh run. Server-sent events (125, needs a
  streamed response API), multipart uploads (108), and content negotiation
  (126) follow; rate limiting still waits for section 15, question 9.

### 2026-12-06: ETags and 304 for dynamic responses (growth loop, sixth run)

Issue [#72](https://github.com/messeb/volt/issues/72). Sixth pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only the docs commit
recording 1.6.0 since `v1.6.0`).

- **Research (read 2026-12-06).** Search results only; no primary page was
  fetched, so the Express and Javalin claims rest on snippets:
  - Express: the `etag` app setting takes `true`, `false`, `'weak'`,
    `'strong'`, or a function; weak ETags are on by default and a matching
    `If-None-Match` gets `304` through the `fresh` check (community answers
    describing Express 4; the 5.x default is still *unverified*).
  - Ktor: the `ConditionalHeaders` plugin answers `304` (or `412`) from
    `ETag` and `Last-Modified` versions the application supplies through
    `EntityTagVersion` and `LastModifiedVersion`; static files get
    `Last-Modified` automatically
    ([Ktor docs](https://ktor.io/docs/server-conditional-headers.html)).
  - Javalin: no ETag setting found for dynamic responses (*unverified*; only
    2019 Slack threads came up). It has server-sent events (`SseClient` in the
    [6.1.1 Javadoc](https://javadoc.io/static/io.javalin/javalin/6.1.1/io/javalin/http/sse/SseClient.html))
    and multipart uploads (`UploadedFile` in the
    [6.1.1 Javadoc](https://javadoc.io/static/io.javalin/javalin/6.1.1/io/javalin/http/UploadedFile.html)).
  - Volt answered conditional requests only for static files
    (`If-Modified-Since`); a polled JSON endpoint resent its whole body.
- **ICE.** ETags 5 x 7 x 8 = **280** (rescored from 168: the buffered response
  body and the `304` path already existed, and Ktor confirmed the demand);
  compression 180; health check 162; server-sent events 125; multipart uploads
  6 x 6 x 3 = 108; signed cookies 100; rate limiting still **needs
  maintainer**. The docs ideas (3: 405, 4: 384) were skipped again because the
  run asked for a feature. ETags won: they are an Express default, they help
  the polling clients that small internal services usually have, and they fit
  in one opt-in call with no new type. Compression stayed the runner-up for the
  same reason as before: a proxy usually does it.
- **Shipped.** `Volt.etags()`, off by default. `200` in-memory responses to
  `GET` and `HEAD` get `ETag: W/"<length>-<hash>"` (first 128 bits of
  SHA-256, base64url), and a matching `If-None-Match` turns them into `304`
  without body or `Content-Type`, keeping `Cache-Control`, `Set-Cookie`,
  request IDs, and security headers. A valid handler-set `ETag` is kept and
  compared instead. Comparison is weak, `*` and lists work, and the
  `If-None-Match` parser is strict: one malformed element makes the whole field
  non-matching instead of guessing. Static files, errors, redirects, other
  statuses, and other methods are untouched.
- **What it taught.** The cheap mutation check paid off: the first test set
  missed a lax list parser (it skipped one junk character between tags), so a
  test with `"x";<tag>` was added. Express's `fresh` splits on commas, which
  breaks on tags that contain commas; a small scanner per RFC 9110 was not more
  code than the split.
- **Version.** New public API, backward compatible: minor, 1.7.0.
- **Released.** [v1.7.0](https://github.com/messeb/volt/releases/tag/v1.7.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#73](https://github.com/messeb/volt/pull/73) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#74](https://github.com/messeb/volt/pull/74) (versions only) merged with a
  merge commit, and `v1.7.0` is reachable from `main`. Verified as a stranger:
  the jar (124,268 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a source-launcher program run against the release
  jar over a real socket got `200` with `ETag: W/"8-A3ySFO73TMOIfzpPCFtOFw"`
  for `{"id":1}`, then `304` with no body or `Content-Type` but with
  `X-Content-Type-Options: nosniff`; a handler's `"v7"` answered `W/"v7"` with
  `304`; and a malformed `"x";<tag>` got the full `200`.
- **Release friction.** None this time: every job on PR #73, on the
  `release/1.7.0` push, and on back-merge PR #74 passed on the first run, so the
  Maven Central `429` from the 1.6.0 release did not recur.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.7.0 0 (read
  right after the agent's own download; the counter lags), v1.6.0 2 (0 at the
  last reading), v1.5.0 2. The rises again match the agents' own verification
  downloads; still no sign of external use.
- **Next.** The docs track is now overdue for a sixth run: idea 3 ("Limits"
  section) and idea 4 (`llms.txt` and a user `SKILL.md`). Feature candidates
  left: compression (180), server-sent events (125, needs a streamed response
  API), multipart uploads (108, large parser surface); rate limiting still
  waits for section 15, question 9.

### 2026-12-06: cookies with secure defaults (growth loop, fifth run)

Issue [#67](https://github.com/messeb/volt/issues/67). Fifth pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only the docs commit
recording 1.5.0 since `v1.5.0`).

- **Research (read 2026-12-06).** Search results and Javadoc snippets; the
  official Express API page did not come up, so its option list rests on a
  secondary guide:
  - Express: `res.cookie()` and `res.clearCookie()` are built in, with
    `httpOnly`, `secure`, `sameSite`, `maxAge`, `domain`, and `path` options,
    `path` defaulting to `/`; `httpOnly` is off by default
    ([flaviocopes.com](https://flaviocopes.com/express-cookies/), secondary;
    reading request cookies needs the `cookie-parser` middleware).
  - Javalin: `ctx.cookie(...)` and an `io.javalin.http.Cookie` class with
    `getSameSite`/`setSameSite`
    ([6.1.1 Javadoc](https://javadoc.io/static/io.javalin/javalin/6.1.1/io/javalin/http/Cookie.html)).
  - Jooby: `Context.setResponseCookie(Cookie)` and a `SameSite` enum; a value
    that needs `Secure` (that is, `None`) on a cookie without it throws
    `IllegalArgumentException`
    ([4.2.0 `SameSite` Javadoc](https://javadoc.io/static/io.jooby/jooby/4.2.0/io.jooby/io/jooby/SameSite.html)).
  - Browsers treat a cookie without `SameSite` as `Lax`, and drop
    `SameSite=None` without `Secure`
    ([web.dev](https://web.dev/articles/samesite-cookies-explained)).
  - Volt had no cookie API: handlers parsed `Cookie` by hand and wrote
    `Set-Cookie` strings themselves, which is where `HttpOnly` gets forgotten
    and a `;` in a value injects attributes.
- **ICE.** Cookies 7 x 8 x 8 = **448**; ETag for dynamic responses (Express sets
  a weak ETag by default, *unverified* for the current version) 4 x 6 x 7 =
  168; compression 180; health check 162; server-sent events 125; rate limiting
  still **needs maintainer**. The docs ideas (3: 405, 4: 384) were skipped again
  because the run asked for a feature. Cookies won: every compared framework
  has them, any login or UI preference needs them, and the defaults can be
  stricter than Express's (`HttpOnly` on). Compression stayed the runner-up for
  the same reason as before: a proxy usually does it.
- **Shipped.** `ctx.cookie(name)` and `ctx.cookies()` read request cookies
  (first value wins, malformed pairs skipped, quotes removed, no URL decoding).
  `ctx.cookie(name, value)`, `ctx.cookie(Cookie)`, and `ctx.clearCookie(...)`
  write `Set-Cookie`. `Cookie` is immutable, defaults to `Path=/`, `HttpOnly`,
  and `SameSite=Lax`, and refuses non-token names, values outside the RFC 6265
  cookie octets, more than 4096 bytes of name and value, `;` or control
  characters in `Path`, and anything but host-name characters in `Domain`.
  `SameSite=None` without `Secure` and broken `__Secure-`/`__Host-` prefix rules
  fail when the header is written. Messages and `toString()` never contain the
  value.
- **What it taught.** Strict validation removed the need for any escaping: by
  refusing everything outside the cookie octets, the `Set-Cookie` writer is a
  plain concatenation that cannot be injected. `Secure` stays opt-in, unlike
  `HttpOnly`, because a default that silently drops the cookie on a plain-HTTP
  dev server would cost more trust than it buys.
- **Version.** New public API, backward compatible: minor, 1.6.0.
- **Released.** [v1.6.0](https://github.com/messeb/volt/releases/tag/v1.6.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#68](https://github.com/messeb/volt/pull/68) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#69](https://github.com/messeb/volt/pull/69) (versions only) merged with a
  merge commit, and `v1.6.0` is reachable from `main`. Verified as a stranger:
  the jar (121,289 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a source-launcher program run against the release
  jar over a real socket got `session=abc; Path=/; Max-Age=28800; Secure;
  HttpOnly; SameSite=Lax`, read the cookie back past a malformed `junk` pair,
  cleared it with `Max-Age=0`, and saw a `;Domain=` injection refused with a
  generic `500` and no `Set-Cookie`.
- **Release friction.** The quickstart job on the `release/1.6.0` push failed
  with a Maven Central `429 Too Many Requests` (infrastructure, not code). The
  release candidate had already published and the Release workflow does not
  gate on that job, so the release went ahead; the same quickstart passed on
  PR #68 and on the back-merge PR #69.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.6.0 0 (read
  right after the agent's own download; the counter lags), v1.5.0 2 (0 at the
  last reading), v1.4.0 2, v1.3.0 2. The rises again match the agents' own
  verification downloads; still no clear sign of external use.
- **Next.** The docs track, now overdue for a fifth run: idea 3 ("Limits"
  section; the README still repeats the body-limit caveat twice) and idea 4
  (`llms.txt` and a user `SKILL.md`). Signed cookies or sessions would be the
  natural follow-up feature but widen the scope (key management); rate limiting
  still waits for section 15, question 9.

### 2026-12-06: security headers on every response (growth loop, fourth run)

Issue [#62](https://github.com/messeb/volt/issues/62). Fourth pass of the
`growth-loop` skill, started by the scheduled job with the prompt "Do next
feature"; phase 0 found no open PR and nothing unreleased (only the docs commit
recording 1.4.0 since `v1.4.0`).

- **Research (read 2026-12-06).** `cdn.jsdelivr.net`, `javadoc.io`, and
  `docs.spring.io` were blocked by this session's network policy, so these come
  from search-result snippets:
  - Express: `helmet()` sets 13 response headers in one `app.use` call; its
    8.x README names `Content-Security-Policy`, `Cross-Origin-Opener-Policy`,
    `Cross-Origin-Resource-Policy`, `Strict-Transport-Security`
    (`max-age=31536000; includeSubDomains`), `Referrer-Policy: no-referrer`,
    `X-Content-Type-Options`, and `X-XSS-Protection: 0`
    ([helmet 8.3.0 README](https://cdn.jsdelivr.net/npm/helmet@8.3.0/README.md),
    snippet only; full list *unverified*).
  - Spring Security writes `Cache-Control: no-cache, no-store, max-age=0,
    must-revalidate`, `X-Content-Type-Options: nosniff`, and
    `X-Frame-Options: DENY` by default, and backs off when the application sets
    its own cache headers
    ([reference](https://docs.spring.io/spring-security/reference/features/exploits/headers.html),
    snippet only).
  - Javalin ships a bundled `GlobalHeadersPlugin` "with a focus on the OWASP
    secure headers project", configured by hand
    ([6.1.0 Javadoc](https://javadoc.io/static/io.javalin/javalin/6.1.0/io/javalin/plugin/bundled/GlobalHeadersPlugin.html),
    snippet only). Ktor's `DefaultHeaders` adds `Server` and `Date` only
    ([Ktor docs](https://ktor.io/docs/server-default-headers.html)). No Jooby
    security-headers handler found (*unverified*).
  - Volt's own README said that error handling resets headers, so security
    headers set in middleware vanish from `404`, `431`, and `500` responses
    unless every exception mapper restores them.
  - Unchanged: rate limiting (needs maintainer, question 9), compression,
    server-sent events.
- **ICE.** Security headers 6 x 7 x 8 = **336**; compression 5 x 6 x 6 = 180;
  health check 3 x 6 x 9 = 162; server-sent events 5 x 5 x 5 = 125; rate
  limiting 216 but **needs maintainer**. The docs ideas (3: Limits section,
  405; 4: `llms.txt` and skill, 384) score higher, but this run was asked for a
  feature, and the skill prefers shipped code then. Security headers won: they
  turn the "secure defaults" claim into one line, fix a gap the README itself
  documented (headers lost on error responses), and match Express's most common
  first-week middleware. Compression was the runner-up again: a proxy usually
  does it, and it touches every response body.
- **Shipped.** `Volt.securityHeaders()` and `securityHeaders(SecurityHeaders)`.
  The defaults are `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`,
  `Referrer-Policy: no-referrer`, `Cross-Origin-Opener-Policy: same-origin`, and
  `Cross-Origin-Resource-Policy: same-origin`; CSP and HSTS are opt-in through
  `contentSecurityPolicy` and `strictTransportSecurity`. The headers are added
  when the response is written, so they reach every status, static files, and
  `304`, and a response that sets one itself keeps its value (Spring's
  "back off" rule). Names must be tokens, values must not hold control
  characters, and framing headers are refused.
- **What it taught.** Adding the headers at commit time rather than in a filter
  made "errors included" free: the same hook that returns the request ID covers
  every response path. CSP was left out of the defaults on purpose: Volt now
  serves HTML (1.2.0, 1.4.0), and a strict API policy would break those pages.
- **Version.** New public API, backward compatible: minor, 1.5.0.
- **Released.** [v1.5.0](https://github.com/messeb/volt/releases/tag/v1.5.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#63](https://github.com/messeb/volt/pull/63) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#64](https://github.com/messeb/volt/pull/64) (versions only) merged with a
  merge commit, and `v1.5.0` is reachable from `main`. Verified as a stranger:
  the jar (115,589 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a source-launcher program run against the release
  jar over a real socket got all five defaults plus an opt-in HSTS header on
  `200`, `404`, and `500` (the `500` body stayed generic), kept a handler's own
  `X-Frame-Options: SAMEORIGIN`, and saw a CRLF value refused.
- **Release friction.** None. The back-merge PR was `unstable` until its checks
  finished, then `clean`.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.5.0 0 (read
  right after the agent's own download; the counter lags), v1.4.0 2 (0 at the
  last reading), v1.3.0 2, v1.2.0 3, v1.1.0 2, v1.0.1 2. The rises match the
  agents' own verification downloads; still no clear sign of external use.
- **Next.** The docs track, now overdue for a fourth run: idea 3 ("Limits"
  section) and idea 4 (`llms.txt` and a user `SKILL.md`). Rate limiting still
  waits for section 15, question 9.

### 2026-12-06: static resources from the class path (growth loop, third run)

Issue [#57](https://github.com/messeb/volt/issues/57). Third pass of the
`growth-loop` skill, started by the scheduled job; phase 0 found no open PR and
nothing unreleased (only the docs commit recording 1.3.0 since `v1.3.0`).

- **Research (read 2026-12-06).** Search results and Javadoc pages; the
  current Javalin static-files guide page did not come up, so its details rest
  on the Javadoc and Javalin's own AI page:
  - Class path static files: Javalin's `Location.CLASSPATH` is documented as
    "static resources are available in the classpath (jar)"
    ([6.0.0 Javadoc](https://javadoc.io/static/io.javalin/javalin/6.0.0/io/javalin/http/staticfiles/Location.html)),
    used as `config.staticFiles.add("/public", Location.CLASSPATH)`
    ([javalin.io/ai](https://javalin.io/ai)). Jooby's
    `AssetSource.create(ClassLoader, String)` serves class path files and
    "for security reasons root of classpath/ is disallowed"
    ([3.0.4 Javadoc](https://www.javadoc.io/static/io.jooby/jooby/3.0.4/io.jooby/io/jooby/handler/AssetSource.html);
    4.x *unverified*). Vert.x's class path exfiltration bug
    ([CVE-2023-24815](https://nvd.nist.gov/vuln/detail/CVE-2023-24815), previous
    entry) shows what happens without that rule.
  - Health checks: Helidon SE 4 puts them under `/observe/health` with a
    separate `helidon-webserver-observe-health` artifact and built-in deadlock,
    disk, and heap checks
    ([Helidon SE health guide](https://helidon.io/docs/v4/se/guides/health)).
  - Body limits: Express's `express.json()` defaults to a 100 kB limit and
    answers `413` (secondary sources only, for example
    [fast.io](https://fast.io/resources/express-body-parser-limit/);
    *unverified* against the body-parser README). Volt already bounds bodies
    and answers `413`, so this is no gap.
  - Unchanged: rate limiting (Ktor, Jooby), compression (Ktor), server-sent
    events (needs a streamed response API).
- **ICE.** Class path resources 5 x 7 x 6 = **210** (confidence up from 6: two
  competitors confirmed, and the token-free path is a single release jar that
  could not carry its own UI); rate limiting 6 x 6 x 6 = 216 but **needs
  maintainer** (see section 15, question 9), so it was skipped; health check
  rescored 3 x 6 x 9 = 162 (in Volt it is one `get` already, and Helidon's
  value is the built-in checks, which are out of scope); compression
  5 x 6 x 6 = 180; server-sent events 5 x 5 x 5 = 125. Class path resources
  won: it completes the static-files story from 1.2.0, fits the single-jar
  distribution, and lets Volt show Jooby's "no class path root" rule as a
  secure default. Compression was the runner-up: proxies usually do it, and it
  touches every response.
- **Shipped.** `Volt.staticResources(prefix, root, options...)` and an
  overload with a `ClassLoader`. Resources come from class path directories
  (through the same real-path and dotfile checks as `staticFiles`) and from
  jars (streamed from the entry, `Content-Length` from its size,
  `Last-Modified` from its time). The class path root, dot segments, and
  unknown URL schemes are refused; requests use the `staticFiles` `404` rules.
- **What it taught.** A class path lookup cannot tell a missing directory from
  one that a jar records without a directory entry, so a directory request
  tries `index.html` below it rather than asking whether it is a directory.
  The root check at registration also hid the root validation from the tests
  when only jars were used, because a jar has no resource named `""`; the test
  now uses a class path directory too.
- **Version.** New public API, backward compatible: minor, 1.4.0.
- **Released.** [v1.4.0](https://github.com/messeb/volt/releases/tag/v1.4.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#58](https://github.com/messeb/volt/pull/58) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#59](https://github.com/messeb/volt/pull/59) (versions only) merged with a
  merge commit, and `v1.4.0` is reachable from `main`. Verified as a stranger:
  the jar (112,222 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a source-launcher program run against the release
  jar plus a separate `ui.jar` served `index.html` for `/` and `/docs`,
  `site.css` as `text/css` with `nosniff` and a `Content-Length`, answered
  `404` for `/../secret.properties` and `/%2e%2e/secret.properties` (a file at
  the jar's root), and refused `/` as the root.
- **Release friction.** None in the pipeline. One transient `502` from the
  GitHub API while polling the release branch; the next poll succeeded.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.4.0 0 (read
  right after the agent's own download; the counter lags), v1.3.0 1 (0 at the
  last reading; the agent's own verification download), v1.2.0 2, v1.1.0 2,
  v1.0.1 2. Still no sign of external downloads.
- **Next.** Answer section 15, question 9 (rate limiting). Without an answer,
  the docs track is overdue: idea 3 ("Limits" section) and idea 4
  (`llms.txt` and a user `SKILL.md`) before another feature, because downloads
  still show no external use.

### 2026-12-06: request IDs (growth loop, second run)

Issue [#52](https://github.com/messeb/volt/issues/52). Second pass of the
`growth-loop` skill, started by the scheduled job; phase 0 found no open PR and
nothing unreleased.

- **Research (read 2026-12-06).** `ktor.io` and `hexdocs.pm` were blocked by
  this session's network policy, so these come from search-result snippets and
  the sources recorded in the previous entry:
  - Request IDs: Apache APISIX's `request-id` plugin keeps a non-empty incoming
    `X-Request-Id`, generates one otherwise (uuid, nanoid, ksuid, ...), and
    returns it in the response by default
    ([APISIX docs](https://apisix.apache.org/docs/apisix/plugins/request-id/)).
    Elixir's `Plug.RequestId` keeps an incoming `x-request-id` only within a
    length range and returns it
    ([Plug 1.14 docs](https://hexdocs.pm/plug/1.14.2/Plug.RequestId.html),
    snippet only). Ktor has `CallId`
    ([API](https://api.ktor.io/ktor-server/ktor-server-plugins/ktor-server-call-id/io.ktor.server.plugins.callid/-call-id.html),
    previous entry). No built-in request-ID feature found for Javalin or Jooby
    (*unverified*; both leave it to a `before` handler), and Helidon SE covers
    the need through tracing spans
    ([Helidon SE tracing](https://helidon.io/docs/v4/se/tracing)).
  - Rate limiting: the Jooby 4.4.0 Javadoc index lists a `RateLimitHandler`
    ([index](https://javadoc.io/static/io.jooby/jooby/4.4.0/index-all.html),
    snippet only), so two reviewed competitors now ship one (Ktor, Jooby).
  - Unchanged from the previous pass: health checks (Helidon, Jooby),
    compression (Ktor), server-sent events (needs a streamed response API),
    classpath resources for `staticFiles`.
- **ICE.** Request IDs 5 x 6 x 8 = **240**; rate limiting 6 x 6 x 6 = 216;
  health check 4 x 6 x 9 = 216; classpath static resources 5 x 6 x 6 = 180;
  compression 5 x 6 x 6 = 180; server-sent events 5 x 5 x 5 = 125. Request IDs
  won: they strengthen two existing claims (the GDPR-friendly request log and
  secure defaults, because a naive filter echoes an unvalidated header) and fit
  one session. Rate limiting stays the runner-up: Jooby's handler raises its
  impact, but its client key is personal data (section 12) and it needs
  per-process state, so it is a bigger design.
- **Shipped.** `Volt.requestIds()` and `requestIds(headerName)`. A single
  incoming ID of 1 to 128 characters from `A-Z a-z 0-9 - _ . : + / = @` is
  kept; anything else (missing, empty, repeated, overlong, spaces, control or
  separator characters) is replaced by a random UUID rather than echoed.
  `Context.requestId()` exposes it, every response sends it back (also `404`,
  `431`, `401`, mapped errors, and a handler that tries to set the same header),
  and the `requestLog()` line ends with `id=...`.
- **What it taught.** `RequestLog` is a public record, so adding a `requestId`
  component would break record patterns in user code. The ID therefore reaches
  the built-in log line but not custom sinks. **Needs maintainer:** accept that
  source break in a minor release, or wait for 2.0.
- **Version.** New public API, backward compatible: minor, 1.3.0.
- **Released.** [v1.3.0](https://github.com/messeb/volt/releases/tag/v1.3.0)
  on 2026-12-06 by the scheduled run, with no human step: feature PR
  [#53](https://github.com/messeb/volt/pull/53) squash-merged, Prepare Release
  and Release started with `repository_dispatch`, back-merge
  [#54](https://github.com/messeb/volt/pull/54) merged with a merge commit, and
  `v1.3.0` is reachable from `main`. Verified as a stranger: the jar
  (105,814 bytes) and `.sha256` downloaded without credentials,
  `sha256sum -c` passed, and a program run against the release jar kept a safe
  `X-Request-Id: edge-42`, replaced `a b<script>` with a UUID, sent an ID on a
  `404`, and logged `GET /hi 200 51 ms id=edge-42`.
- **Release friction.** None. The only snag was in the agent's own wait loop
  (it polled `release/1.3.0` before Prepare Release had created it), not in
  the pipeline.
- **Metric baseline (read 2026-12-06).** Jar `download_count`: v1.3.0 0 (read
  minutes after the agent's own verification download, so the counter lags),
  v1.2.0 2, v1.1.0 2, v1.0.1 2. Every count so far is explained by the agent's
  own verification downloads, so external downloads are still effectively zero.
  Distribution, not features, is now the binding constraint: ideas 3 to 5 (the
  "Limits" section, `llms.txt`, and the comparison page) deserve a docs pass
  before the next feature.
- **Next.** Rate limiting (runner-up) if the maintainer accepts an in-memory,
  per-instance limiter keyed by something the app chooses; otherwise classpath
  resources for `staticFiles`. Idea 3 (one "Limits" section) stays next on the
  docs track.

### 2026-12-06: static file serving (growth loop, first run of the skill)

Issue [#43](https://github.com/messeb/volt/issues/43). First pass of the
`growth-loop` skill ([#42](https://github.com/messeb/volt/pull/42)).

- **Research (read 2026-12-06).** Candidates are the features users reach for
  in their first week, checked against what comparable frameworks ship:
  - Static files are the one middleware Express still builds in
    ([express.static](https://expressjs.com/en/starter/static-files.html)).
    Javalin 7 (released 2026-02-22,
    [announcement](https://javalin.io/news/javalin-7.0.0-stable.html)) configures
    them with `config.staticFiles.add`
    ([docs](https://javalin.io/documentation)). Jooby has `assets(...)`
    ([1.x Javadoc](https://www.javadoc.io/static/org.jooby/jooby/1.1.0/org/jooby/Jooby.html);
    4.x API *unverified*). Helidon SE 4 lists static content among its WebServer
    features ([InfoQ](https://www.infoq.com/articles/helidon-4-adopts-virtual-threads)).
    Vert.x has `StaticHandler`
    ([5.0.12 API](https://vertx.io/docs/5.0.12/apidocs/io/vertx/ext/web/handler/StaticHandler.html)).
  - Hand-written file handlers are where path bugs come from. Vert.x's
    StaticHandler had a Windows traversal bug
    ([CVE-2019-17640](https://advisories.gitlab.com/pkg/maven/io.vertx/vertx-web/CVE-2019-17640)),
    a classpath exfiltration bug
    ([CVE-2023-24815](https://nvd.nist.gov/vuln/detail/CVE-2023-24815)), and a
    cache denial bug ([CVE-2026-1002](https://access.redhat.com/security/cve/cve-2026-1002)).
  - Rate limiting: Ktor ships a `RateLimit` plugin
    ([Ktor 3.6.2 docs](https://ktor.io/docs/server-rate-limit.html)). Javalin
    only had a small util class (3.7.0, 2020,
    [news](https://javalin.io/news/2020/01/01/javalin-3.7.0-released.html)). For
    Express it is a third-party package (`express-rate-limit`); source not
    re-read, *unverified*.
  - Request IDs: Ktor `CallId`
    ([API](https://api.ktor.io/ktor-server/ktor-server-plugins/ktor-server-call-id/io.ktor.server.plugins.callid/-call-id.html)).
  - Health checks: Helidon (`/health`, 204 when up,
    [guide](https://helidon.io/docs/v4/se/guides/health)) and Jooby metrics
    (`/sys/healthCheck`, [docs](https://jooby.io/modules/metrics)).
  - Compression: Ktor `Compression` (same Ktor docs); Express needs a package.
- **ICE.** Static files 8 x 8 x 6 = **384**; request IDs 5 x 6 x 8 = 240;
  rate limiting 6 x 6 x 6 = 216 (needs a client key, which is personal data
  under section 12, and per-process state); health check 4 x 6 x 9 = 216 (it is
  already one line of routing); compression 5 x 6 x 6 = 180; server-sent events
  5 x 5 x 5 = 125. Static files won: it is the one feature every reviewed
  competitor and Express itself ship, it makes the "Express-like" claim
  concrete, and it gives "secure defaults" a showcase. Request IDs were the
  runner-up: cheap, but nobody's first-week blocker.
- **Shipped.** `Volt.staticFiles(prefix, directory, options...)`. It streams
  files, sets `Content-Type`, `X-Content-Type-Options: nosniff`, and
  `Last-Modified`, answers `If-Modified-Since` with `304`, and serves
  `index.html` for directories. It has no listings and no redirects (a
  directory redirect is a classic open-redirect source). Traversal in any
  encoding, dotfiles, and symlinks that leave the root all answer `404`. Files
  are an ordinary route, so a default `apiKey` protects them unless the route
  passes `Auth.none()`.
- **What it taught.** Responses were byte arrays only. Serving files needed a
  streamed body, which `Context` now has internally. The same path can later
  back a public `ctx.file(...)` like Express `res.sendFile`.
- **Version.** New public API, backward compatible: minor, 1.2.0.
- **Released.** [v1.2.0](https://github.com/messeb/volt/releases/tag/v1.2.0)
  on 2026-12-06, started by the agent with `repository_dispatch`
  (Prepare Release, the `1.2.0-rc` publish, then Release), back-merged with a
  merge commit in [#47](https://github.com/messeb/volt/pull/47). Verified as a
  stranger: the jar (104,155 bytes) and `.sha256` downloaded without
  credentials, `sha256sum -c` passed, and a program run against the release
  jar served `index.html`, answered `404` for `/.env` and `/%2e%2e/secret.txt`,
  and still required the app-wide API key on `/api/health`.
- **Release friction.** None: the first release with no human click. The only
  manual step left is the maintainer's review, which happened after the fact
  (see the trust fix below).
- **Metric baseline (read 2026-12-06).** Release asset `download_count`:
  v1.2.0 jar 0, v1.1.0 jar 2, v1.0.1 jar 2. The 1.0.1 and 1.1.0 counts are
  most likely the agent's own verification downloads, so external downloads
  are effectively zero. The counter lags; re-read it a week after a release.
- **Trust fix found during the run.** A maintainer review of the new skill
  found that phase 0 would resume and release *any* open `feat/` or `fix/`
  PR, including one from a fork. Fixed before the release in
  [#45](https://github.com/messeb/volt/pull/45): unattended runs resume only
  PRs whose head repository is `messeb/volt` and whose author is `messeb` (or
  that carry an `agent-resume` label `messeb` applied), and report anything
  else as a blocker. Lesson: an agent loop that can release needs an explicit
  trust boundary on its inputs, not just on its own commands.
- **Next.** Request IDs (runner-up). Then classpath resources for
  `staticFiles`, so a single jar can carry its UI. Idea 3 (one "Limits"
  section) stays next on the docs track.

### 2026-12-06: built-in request logging (feature, not in the ICE list)

Issue [#34](https://github.com/messeb/volt/issues/34).

- **Why this, not idea 3.** The maintainer asked for the next *feature* that
  adds value. Idea 3 (one "Limits" section) is a docs task, so it stays next on
  the growth track. Of the gaps the README itself named (rate limiting, request
  logging, metrics, TLS), request logging is the one nearly every service needs
  on day one. It needs no dependency, and it hardens the "secure defaults"
  claim instead of adding risk.
- **Shipped.** `Volt.requestLog()` writes `GET /users/42 200 3 ms` to the
  `System.Logger` named `net.messeb.volt.RequestLog`. `Volt.requestLog(sink)`
  hands each `RequestLog` (method, path, status, duration) to the application.
  Entries are recorded after the response is written, so they cover what an
  `after` filter misses: requests rejected before middleware runs (`431`), and
  the final status after error mapping.
- **Safe by default, as a selling point.** Entries leave out query strings
  (`Auth.query` keys live there), headers, and client IP addresses (personal
  data under the GDPR, see section 12). Paths stay percent-encoded, so a
  request cannot forge log lines. A comparison page (idea 5) can show this:
  "access logs that are GDPR-friendly and credential-free by default".
- **Version.** New public API, backward compatible: minor.
  [v1.1.0](https://github.com/messeb/volt/releases/tag/v1.1.0) shipped it on
  2026-12-06, the first release started with `repository_dispatch`
  ([#39](https://github.com/messeb/volt/pull/39)), and was verified from the
  release jar.
- **Next.** Idea 3 (one "Limits" section) on the growth track. On the feature
  track, rate limiting is the next gap the README names, and the `RequestLog`
  sink is a natural place to count requests for metrics later.

### 2026-12-06: GitHub-only distribution, token-free download (1.0.1)

Issue [#29](https://github.com/messeb/volt/issues/29), pull requests
[#30](https://github.com/messeb/volt/pull/30) and
[#31](https://github.com/messeb/volt/pull/31) (release), release
[v1.0.1](https://github.com/messeb/volt/releases/tag/v1.0.1).

- **Decision (maintainer).** Volt is distributed on GitHub only: GitHub
  Packages for Maven and Gradle builds, GitHub Releases for downloads. Maven
  Central is out of scope. The Maven Central idea is gone from the ranking, and
  open question 2 is answered.
- **Consequence.** GitHub Packages needs a token for every Maven or Gradle
  install, public packages included. That friction stays for build-tool users
  and is accepted. The plan now treats the release jar as the zero-setup path.
- **Shipped.** The Release workflow attaches `volt-X.Y.Z.jar` and its SHA-256
  checksum to every GitHub Release. Release assets download without a token.
  The README's "Without a token" section runs the quick start with two
  downloads and `java`: no token, no Maven, no clone. The Release workflow
  stamps that section's version.
- **Version.** Released as 1.0.1, a patch. Nothing since 1.0.0 changes the
  public API: the example fix, the quickstart CI check, docs, and this
  distribution change.
- **Verified.** After the release, the README's "Without a token" steps were
  run exactly as written, with no GitHub credentials, in an empty directory.
  The checksum matched `volt-1.0.1.jar` (96,342 bytes), and the quick start
  answered `{"message":"Hello, Ada"}` with the key, `401` without it, and `ok`
  on `/health`. That is the first install path from a published release that
  needs nothing but a JDK.
- **Release friction found.** A leftover `release/1.0.0` branch blocked
  Prepare Release, and this agent session could neither delete branches nor
  start workflows. Prepare Release now counts a `release/X.Y.Z` branch whose
  `vX.Y.Z` tag exists as released. The maintainer still starts both release
  workflows by hand.
- **New metric.** The GitHub REST API reports `download_count` per release
  asset. That is a public, per-version adoption proxy that needs no telemetry
  and no consent. Bots and CI also download, so read it as a trend, not a user
  count. Baseline: 0 for both assets on release day. One verification download
  had already happened and was not yet counted, so the counter lags; read it
  after a day, not right after a release.
- **Next.** Idea 3, one "Limits" section in the README, is still the best next
  task. After that, idea 4 (`llms.txt` and `SKILL.md`) can point agents at the
  token-free jar.

### 2026-12-06: CI-tested quickstart (idea 1, ICE 504)

Issue [#27](https://github.com/messeb/volt/issues/27), pull request
[#28](https://github.com/messeb/volt/pull/28).

- **Shipped.** `scripts/quickstart-check.sh` checks that the README quick
  start matches `examples/QuickStart.java`, launches the example as documented,
  checks the documented responses (200 with key, 401 without or with a wrong
  key, public `/health`), and compiles every file in `examples/`. CI runs it on
  every pull request in a fresh `maven:3.9-eclipse-temurin-21` container with no
  Maven cache, and writes the timings to the job summary. The README now shows
  how to run the example from a clone without a GitHub Packages token.
- **Found.** The shipped `examples/QuickStart.java` did not start. The JDK
  source launcher ran the `Greeting` record, the first type in the file, and
  failed with "can't find main(String[]) method". No visitor who copied the
  example could have run it. That supports the plan's premise: unverified
  examples are a real funnel leak, not a theoretical one.
- **Baseline** (first clean-container run, Temurin 21.0.12, GitHub-hosted
  runner): build from source with a cold Maven cache 6.0 s, launch to first
  authenticated 200 0.7 s, total 6.7 s. One run only; read it as an order of
  magnitude, not a benchmark.
- **Not measured yet.** The baseline covers the clone path. It excludes
  installing the JDK and Maven, and it does not cover the dependency path a real
  project takes: creating a GitHub token with `read:packages` and editing
  `~/.m2/settings.xml`. That step cannot run anonymously in CI, so it stays
  unmeasured. The friction is probably there, not in the 7 seconds measured
  here.
- **Next.** Idea 3, one "Limits" section in the README (ICE 405), was named
  the best next task. Superseded by the GitHub-only decision above, which came
  first.

## 1. Summary

- Volt's real niche is narrower than "the leading Express-like framework in
  Java". Javalin already holds the "simple Java web framework" slot.
- Volt wins on four checkable claims: a JDK-only core with no runtime
  dependencies, auth as a route option, socket-free tests (`VoltTest`), and
  virtual threads on JDK 21.
- The biggest growth blocker is installation, not features. Maven and Gradle
  users must configure a GitHub Packages token before the dependency resolves.
  Volt stays on GitHub only (decision of 2026-12-06), so the token-free path is
  the jar attached to each GitHub Release.
- Agents are a real audience, but the value of agent-readable docs is a
  hypothesis to test, not a proven channel.
- DDD is a documentation and example track for now. The code has no DDD
  primitives, and the docs must not claim otherwise.
- The timeline runs in four phases over 90 days, then a 6-to-12-month
  horizon. Each phase ends with something to learn, not only something to ship.

## 2. Where Volt stands today

Facts taken from the repository (`README.md`, `CHANGELOG.md`):

- Version 1.11.0, released 2026-12-06 (1.0.0 was 2026-08-14).
- Fluent routing, route-option auth (API key and bearer), CORS, middleware, a
  dependency-free JSON codec, `VoltTest`, request logging (1.1.0), static
  file serving (1.2.0), request IDs (1.3.0), static resources from the
  class path (1.4.0), security headers on every response (1.5.0), cookies
  with secure defaults (1.6.0), opt-in ETags with `304` for dynamic
  responses (1.7.0), safe `Content-Disposition` downloads (1.8.0), opt-in
  gzip compression for in-memory responses (1.9.0), `Accept` negotiation
  with `ctx.accepts(...)` (1.10.0), and typed path parameters with
  ASCII-only digits (1.11.0).
- The README states what is not there yet: built-in rate limiting, metrics,
  and TLS configuration. Request logging was on that list until issue #34. The startup, heap, throughput, and
  jar-size figures are "targets, not verified guarantees", and the current core
  jar is above the size target.
- Distribution is GitHub only. Maven and Gradle installs use GitHub Packages
  and need a token. From 1.0.1, every GitHub Release also carries the jar, which
  downloads without a token. Trying the quick start from a clone needs no
  credentials either, and CI checks that path on every pull request (see
  Progress).

Growth implications:

- Do not claim speed or security numbers the repo does not back up. Use
  "secure defaults for the features it has, with stated limits".
- The README repeats the request-limit caveat in several places. Consolidate
  it into one "Limits" section. That helps humans and makes the docs easier
  for agents to extract.
- Nothing in the code is DDD-specific. `HttpException` mapping and `Context`
  are useful in a DDD application layer, but no example shows aggregates,
  domain errors, or layering.

## 3. Competitors

Adoption figures come from third-party trackers unless marked. Figures marked
*unverified* could not be checked against a primary source. Dates are the date
the source was read.

| Framework | Stated positioning | Adoption signal | Gap Volt can use |
| --- | --- | --- | --- |
| **Javalin** | "A simple web framework for Java and Kotlin", a thin layer over Jetty ([javalin.io](https://javalin.io/), read 2026-12-06) | About 8.3k GitHub stars, Star History page dated 2026-08-05 ([star-history](https://www.star-history.com/javalin/javalin)). Monthly download claim of 2M+ in the 7.0 announcement is *unverified*. | The closest competitor and the usual recommendation for small services. Jetty is a runtime dependency. Auth and testing are plugin or manual work. |
| **Jooby** | "A modular, high-performance web framework for Java and Kotlin"; ships an MCP module and an OpenTelemetry module ([jooby.io](https://jooby.io), read 2026-12-06) | Site shows 4.6.0 undated; a mirror lists 4.5.2 dated 2026-06-03 ([SourceForge mirror](https://sourceforge.net/projects/jooby.mirror/files/v4.5.2/)). Stars *unverified*. | Already markets "AI readiness" through its MCP module. Volt should not out-claim that; it must win on docs and agent-written code. Its breadth is also its complexity cost. |
| **Spark** | "A micro framework for creating web applications in Kotlin and Java 8" ([sparkjava.com](https://sparkjava.com/), read 2026-12-06) | No version or date on the site. Maintenance described as minimal since 2020 by a secondary source; *unverified*. | A migration pool. Volt offers a similar fluent API on JDK 21 virtual threads, with auth built in. |
| **Helidon** | "A cloud-native … Java framework … powered by Java virtual threads"; "Crafted for Microservices and AI" ([helidon.io](https://helidon.io/), read 2026-12-06) | Latest 27.0.0, no date shown. Stars *unverified*. | Same virtual-thread story, aimed at larger microservices. Volt's "handful of endpoints" niche is smaller and easier to explain. |
| **Spring Boot / Spring MVC** | Spring Boot 4.0 notes describe virtual-thread support ([release notes](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Release-Notes)). | Leads adoption. A Vaadin article cites about 14.7% of developers in the 2025 Stack Overflow survey ([vaadin.com](https://vaadin.com/blog/most-popular-java-frameworks-2026)), a secondary source. | Annotations, dependency injection, and starter-tree size. Volt's "one file, no DI, no annotations" is the sharpest contrast. Do not compete on ecosystem. |
| **Quarkus** | Quarkus 4.0 announced 2026-11-25 on Java 21+, networking on Vert.x 5 ([quarkus.io](https://quarkus.io/blog/quarkus-4-0-released/)). | About 15.6k stars per [Libhunt](https://www.libhunt.com/compare-quarkus-vs-micronaut-core), date unclear; *unverified*. | Build-time processing and native-image focus. Not an Express-like API. |
| **Micronaut** | No 2026 release found. | About 6.4k stars per Libhunt; *unverified*. | Compile-time dependency injection and framework weight. Same contrast as Spring. |
| **Vert.x** | Reactive toolkit; underlies Quarkus 4. | About 14.6k stars per [InfoWorld](https://www.infoworld.com/article/4066620/the-best-java-microframeworks-to-learn-now.html), article about 416 days old; *stale*. | Asynchronous style. Volt's blocking-on-virtual-threads model is the explicit alternative. |
| **Ktor** | Kotlin-first asynchronous framework; 3.6.0 dated 2026-09-18 ([JetBrains](https://blog.jetbrains.com/ktor/2026/09/18/ktor-3-6-0-is-now-available/)). | Stars *unverified*. | Kotlin. Useful as an API-philosophy reference only. |

**First-week features (read 2026-12-06).** Static files are built into Express
and every reviewed Java framework (Javalin `config.staticFiles`, Jooby
`assets`, Helidon static content, Vert.x `StaticHandler`); Volt has them from
1.2.0. Ktor ships `RateLimit`, `CallId`, and `Compression` plugins
([docs](https://ktor.io/docs/server-rate-limit.html)). Helidon and Jooby expose
health endpoints. Jooby 4.4.0 also lists a `RateLimitHandler`, and APISIX and
Ktor return request IDs (Volt has them from 1.3.0). Javalin
(`Location.CLASSPATH`) and Jooby (`AssetSource`, which refuses the class path
root) serve files from the class path; Volt does from 1.4.0
(`staticResources`). Express apps add `helmet()` for security headers, Spring
Security writes `nosniff` and `X-Frame-Options: DENY` by default, and Javalin
bundles a `GlobalHeadersPlugin`; Volt has `securityHeaders()` from 1.5.0.
Express (`res.cookie`), Javalin (`ctx.cookie`), and Jooby (`setResponseCookie`,
`SameSite=None` requires `Secure`) have cookie helpers; Volt has them from 1.6.0
with `HttpOnly` on by default. Express sets weak ETags by default and Ktor has
`ConditionalHeaders`; Volt has opt-in `etags()` for dynamic responses from 1.7.0.
Express has `res.attachment` and `res.download`; Volt has `ctx.attachment(...)`
with refused control and bidirectional characters from 1.8.0. Javalin compresses
responses itself (`CompressionStrategy`), Express uses the `compression`
middleware (1 KB threshold, skips `no-transform`), and Ktor, Jooby, and Helidon
have it too; Volt has opt-in gzip `compression()` from 1.9.0.
Express has `req.accepts` and `res.format` for `Accept` negotiation; Volt has
`ctx.accepts(...)` and `NotAcceptable` from 1.10.0.
Javalin (`pathParamAsClass`) and Jooby (`ctx.path("id").intValue()`) convert
path parameters; Volt has `pathInt` and `pathLong` from 1.11.0. Helidon SE 4
ships server-sent events (`SseSink`). Javalin has `app.sse` with `SseClient` and Jooby `ServerSentEmitter`; Javalin streams with `ctx.result(InputStream)`, and Volt has `ctx.stream(...)` from 1.14.0. Express ignores a trailing slash by
default, Javalin (`ignoreTrailingSlashes`) and Ktor (`IgnoreTrailingSlash`) make
it an option, and Spring 6 turned matching off and redirects with
`UrlHandlerFilter`; Volt has opt-in `trailingSlash(...)` from 1.12.0.
Vert.x's `StaticHandler` CVE history (2019, 2023, 2026) shows
file serving is where small frameworks get hurt, so Volt's traversal tests are a
trust asset. Sources are in the 2026-12-06 Progress entry.

**Reading of the market.** "Leading Express-like framework in Java" is a crowded
claim, and Volt will not win it on size or stars. The winnable position is the
combination no reviewed competitor offers: zero runtime dependencies, auth and
testing in the box, JDK 21 virtual threads, and documentation an AI agent can
write correct code from. Jooby's MCP module is the main overlap to watch.

## 4. Where Volt can win

1. **Zero-dependency core.** Javalin, Jooby, and Helidon ship a server stack.
   Volt's JDK-only core is concrete and checkable.
2. **Auth as a route option.** One line in the route definition, with keys kept
   out of error messages.
3. **Tests without sockets.** `VoltTest` drives handlers in memory. Show it in
   the first ten minutes of the quickstart.
4. **Agent-readable surface.** Few Java frameworks publish an `llms.txt` or a
   single skill-style file with snippets that CI verifies. Consumption is
   unproven: one 2026 study found most `llms.txt` files receive no requests
   ([Ahrefs](https://www.ahrefs.com/blog/llmstxt-study/)). The bet is on coding
   agents that read docs directly, not on search. Test it (see Phase 30-60).
5. **Time to first request.** Measure the time from zero to a 200 response on a
   clean machine using only the README. No figure exists yet.
6. **DDD-friendly, later.** The fit is real: thin handlers, domain exceptions
   mapped to HTTP errors. It needs a reference example first.

## 5. Positioning

> For developers and coding agents who need a small JSON or HTTP service that
> works on day one, Volt is a zero-dependency Java 21 framework with an
> Express-like API, built-in auth, and socket-free tests. Unlike Spring Boot,
> Quarkus, or Javalin, it adds no runtime dependencies, no annotations, and no
> dependency injection. Its documentation lets a human or an agent reach a
> correct, tested endpoint from one file.

## 6. Target segments, in priority order

1. **Developers** building a few endpoints, internal tools, or embedded APIs.
   Job: get one correct, authenticated endpoint running in minutes without
   learning a framework.
2. **AI coding agents as a user persona.** Job: generate a correct Volt service
   from a prompt with few retries. Success is measured by the output compiling
   and passing tests, not by opinion.
3. **DDD teams** building small bounded-context services. Job: keep domain code
   free of HTTP while mapping domain errors cleanly. This is a content track,
   not a feature track, for now.

## 7. Growth loop

A library has almost no natural viral loop, because nobody shares a dependency
the way they share a product. The realistic loop is:

> Developer or agent finds a documented example → writes a Volt service → the
> service is kept and maintained (retention) → the maintainer's examples and
> talks bring in the next wave.

The compounding asset is the **verified example and skill corpus**. Every
example that compiles in CI makes the next agent-generated service more likely
to be correct, which makes the next adoption cheaper. This is a hypothesis; the
Phase 30-60 probe tests it.

## 8. Channels and cheap probes

| Channel | Cheap probe | Stop rule |
| --- | --- | --- |
| Install path (release jar without a token, or one copy-paste `settings.xml` snippet for GitHub Packages) | Time install-to-first-200 in a clean container, before and after. | If time to 200 does not drop, the install step is not the bottleneck. |
| `llms.txt` and one `SKILL.md` with CI-verified snippets | Run five fixed prompts (for example, "a bearer-protected endpoint returning 201") with and without the skill. Measure compile and test pass rate. | If the pass rate does not improve, keep the docs and drop the skill. |
| Java community posts | One post with a real 40-line service and a clear limits section. | Track quickstart referrals; repeat only if the quickstart converts. |
| Honest comparison page (Volt vs Javalin vs Spark) | Reproducible code for the same three endpoints in each framework. Show where Javalin wins. | Use Volt's own traffic to judge whether readers return. |
| DDD reference example | One bounded-context example with domain errors mapped to `HttpException`. | Get feedback from two DDD practitioners before promoting it. |
| Teaching ("HTTP without the framework") | One tutorial for students. | Only after the quickstart is stable. |

## 9. Activation

- **Metric:** time from opening the README to a first passing, authenticated
  endpoint in a clean environment. Script it and run it on every release.
  *Done for the clone path:* `scripts/quickstart-check.sh` runs on every pull
  request. Baseline 6.7 s from cold build to first authenticated 200.
- **Fixes, in order:** ~~attach the jar to each GitHub Release for a
  token-free path~~ (done in 1.0.1); give one copy-paste `settings.xml` snippet
  for GitHub Packages; ~~make the quickstart a CI-tested file~~ (done,
  [#28](https://github.com/messeb/volt/pull/28)); merge the repeated caveats
  into one "Limits" section.
- **Retention signals:** a second release upgraded in a dependent project;
  issues or discussions from people other than the maintainer; a project still
  on Volt 90 days after its first commit. Most of these need opt-in telemetry,
  which is a legal decision (see section 11).

## 10. Metrics

- **North star:** weekly active Volt projects, meaning projects that resolved
  Volt and built successfully in the last seven days. Proxies: the
  `download_count` of each release asset from the GitHub REST API (public, per
  version, from 1.0.1); the download total on the GitHub Packages page
  (*assumption*: shown there but not exposed by the API; check); and opt-in
  version-check pings only if the maintainer chooses to add them.
- **Supporting metrics:**
  1. Clean-room time to first authenticated 200, per release. Baseline
     2026-12-06, clone path: 6.7 s (job summary of the `quickstart` CI job).
  2. Pass rate on the five-prompt agent benchmark, with and without the skill.
  3. Quickstart-to-second-page ratio, from cookieless aggregate docs analytics.
  4. Unique contributors and issue reporters per month.
  5. Security reports closed within the target in `SECURITY.md`.

Do not set star or download targets until a baseline exists.

## 11. Growth ideas, ranked

ICE score = Impact × Confidence × Ease, each 1-10. Scores are the author's
judgement, not measurements.

| Rank | Idea | Impact | Confidence | Ease | ICE | Why |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | CI-tested quickstart that runs in a clean container | 7 | 8 | 9 | 504 | Removes the largest unverified claim in the funnel. **Done** ([#28](https://github.com/messeb/volt/pull/28)); found and fixed a broken example. |
| 2 | Attach the jar to each GitHub Release for a token-free download | 7 | 8 | 9 | 504 | Replaces Maven Central, which is out of scope: Volt stays on GitHub. Fixes the try-it path, not the Maven or Gradle path. **Done** (1.0.1). |
| 3 | Consolidate the README into one "Limits" section; verified claims only | 5 | 9 | 9 | 405 | Cheap trust gain; also helps agents extract facts. |
| 4 | `llms.txt` and one `SKILL.md` with verified snippets | 8 | 6 | 8 | 384 | Targets the agent persona directly; weak consumption data, so probe it. |
| 5 | Honest comparison page with reproducible code | 6 | 6 | 7 | 252 | Gives a reason to choose Volt on stated facts. |
| 6 | DDD reference example (domain errors to `HttpException`) | 6 | 6 | 6 | 216 | Gives the DDD segment a concrete artifact. |
| 7 | Agent benchmark: five prompts, with and without the skill | 7 | 5 | 6 | 210 | Makes the AI claim measurable. Publish negative results too. |
| 8 | Java community post with a real service | 6 | 4 | 8 | 192 | Needs a real case study first; do not launch on an empty example. |
| 9 | Jackson-backed `JsonCodec` adapter as a contributor entry point | 4 | 7 | 6 | 168 | Lets contributors add value without touching the core. |
| 10 | Clean-room startup and footprint benchmark | 5 | 4 | 6 | 120 | Only useful once the size target is met or the claim is dropped. |
| 11 | Static file serving (`express.static` equivalent) | 8 | 8 | 6 | 384 | Every reviewed competitor ships it; makes the Express-like claim concrete. **Done** ([#43](https://github.com/messeb/volt/issues/43)). |
| 12 | Request IDs (read or generate, expose on `Context`, add to `RequestLog`) | 5 | 6 | 8 | 240 | Ktor `CallId`, APISIX `request-id`; helps support and log correlation. **Done** ([#52](https://github.com/messeb/volt/issues/52)); custom log sinks need a `RequestLog` change (maintainer). |
| 13 | Built-in rate limiting | 6 | 6 | 6 | 216 | Ktor and Jooby (`RateLimitHandler`, 4.4.0) ship one; README names the gap. Client key is personal data (section 12). **Needs maintainer** (section 15, question 9). |
| 14 | Health-check helper | 3 | 6 | 9 | 162 | Helidon (`/observe/health`) and Jooby have one, but in Volt it is one route already; rescored 2026-12-06 (third run). |
| 15 | Response compression (gzip) | 5 | 8 | 7 | 280 | Express `compression` (1 KB threshold, honours `no-transform`), Ktor plugin, Javalin `CompressionStrategy`, Jooby, Helidon; usually done by the proxy in front. Rescored 2026-12-06 (eighth run). **Done** ([#82](https://github.com/messeb/volt/issues/82)) as opt-in `compression()` for in-memory bodies. |
| 16 | Server-sent events | 5 | 5 | 5 | 125 | Needs a streamed response API first. |
| 17 | Classpath resources for `staticFiles` | 5 | 7 | 6 | 210 | One jar can carry its UI; Javalin (`Location.CLASSPATH`) and Jooby (`AssetSource`, class path root refused) serve from the class path. **Done** ([#57](https://github.com/messeb/volt/issues/57)) as `staticResources`. |
| 18 | Security headers on every response (`helmet()` equivalent) | 6 | 7 | 8 | 336 | Express `helmet`, Spring Security defaults, Javalin `GlobalHeadersPlugin`; makes "secure defaults" one line and survives error responses. **Done** ([#62](https://github.com/messeb/volt/issues/62)). |
| 19 | Cookies: read, set, clear, with `HttpOnly` and `SameSite=Lax` by default | 7 | 8 | 8 | 448 | Express `res.cookie`, Javalin `ctx.cookie`, Jooby `setResponseCookie`; hand-built `Set-Cookie` invites attribute injection. **Done** ([#67](https://github.com/messeb/volt/issues/67)). |
| 20 | ETag for dynamic responses | 5 | 7 | 8 | 280 | Express sets a weak ETag by default (*unverified* for 5.x), Ktor `ConditionalHeaders`; saves bandwidth for polling clients. Rescored 2026-12-06 (sixth run). **Done** ([#72](https://github.com/messeb/volt/issues/72)) as opt-in `etags()`. |
| 21 | Signed cookies or sessions | 5 | 5 | 4 | 100 | Express `cookie-parser` secrets, Jooby sessions; needs key handling and rotation, so a larger scope. |
| 22 | Multipart form uploads | 6 | 6 | 3 | 108 | Javalin `UploadedFile`, Express via `multer`; a hostile-input parser with size, count, and temp-file limits, so a large surface. |
| 23 | Download header (`res.attachment` equivalent) | 4 | 7 | 9 | 252 | Express `res.attachment` and `res.download`; hand-built `Content-Disposition` invites parameter injection and broken non-ASCII names. **Done** ([#77](https://github.com/messeb/volt/issues/77)) as `ctx.attachment(...)`. |
| 24 | Content negotiation (`req.accepts`, `res.format`) | 4 | 7 | 8 | 224 | Express built-ins; hand-written `Accept` checks ignore `q=0` and forget `Vary`. Rescored 2026-12-06 (ninth run). **Done** ([#88](https://github.com/messeb/volt/issues/88)) as `ctx.accepts(...)` and `NotAcceptable`. |
| 25 | Compression for static files and class path resources | 4 | 6 | 5 | 120 | Second slice of #82: JS and CSS are the largest compressible bodies, but they stream, so it needs a streamed gzip path or cached `.gz` siblings. **Done** ([#87](https://github.com/messeb/volt/issues/87)) as streamed gzip inside `compression()`. |
| 26 | Client address behind a trusted proxy (`trust proxy`, `req.ip`) | 4 | 5 | 6 | 120 | Express `trust proxy`; spoofable unless the last proxy overwrites `X-Forwarded-For`, and client IPs are personal data (section 12). **Needs maintainer**, together with rate limiting (section 15, question 9). |
| 27 | Typed path parameters (`pathInt`, `pathLong`, `queryLong`) answering `400` | 3 | 7 | 9 | 189 | Javalin `pathParamAsClass`, Jooby `ctx.path("id").intValue()`; a hand-written `parseInt` is a `500`. Rescored 2026-12-06 (tenth run). **Done** ([#94](https://github.com/messeb/volt/issues/94)), with ASCII-only digits. |
| 28 | Trailing slash handling (`308` redirect or ignore) | 4 | 7 | 8 | 224 | Express `strict: false` by default, Javalin `ignoreTrailingSlashes`, Ktor `IgnoreTrailingSlash`, Spring `UrlHandlerFilter`; `/users/` was a `404`, or the `{id}` route with an empty id. **Done** ([#99](https://github.com/messeb/volt/issues/99)), `STRICT` stays the default. |
| 29 | Streamed responses (`ctx.stream(InputStream)`, `res.sendFile` equivalent) | 5 | 7 | 6 | 210 | Express `res.write`, Javalin `ctx.result(InputStream)`; prerequisite for server-sent events (16). Rescored 2026-12-07 (twelfth run). **Done** ([#114](https://github.com/messeb/volt/issues/114)) as `ctx.stream(...)`; a failed stream drops the connection. |
| 30 | Request timeouts (`connect-timeout` equivalent) | 4 | 5 | 5 | 100 | Express `connect-timeout`, advised against as top-level middleware; a virtual-thread handler cannot be stopped safely, so it could only answer `503` early. |

**Not recommended:** paid stars, purchased reviews, astroturfed Reddit or Hacker
News posts, and "trending" manipulation. These are deceptive, and they undermine
the trust that is the project's main asset.

## 12. Legal and ethical constraints (DE and EU)

*Assumption:* this section was drafted from general knowledge and the plugin's
growth-legal skill. Statute text and regulator guidance were not checked for
this draft. Confirm before acting.

- **No fake stars, reviews, or testimonials.** Presenting manufactured social
  proof as genuine is a misleading commercial practice under German unfair
  competition law (UWG). Purchased stars also breach GitHub's terms.
- **Consent before non-essential tracking.** Analytics on a docs site needs
  consent under the German TDDDG (§25) or equivalent. Prefer cookieless,
  aggregate analytics with no personal data. Any opt-in telemetry for the north
  star is also a consent question.
- **Email and newsletters.** Double opt-in with recorded consent. No purchased
  lists (UWG §7).
- **Operator identification.** A project website needs the usual imprint. Paid
  or sponsored posts must be labelled.
- **Dark patterns.** No fake urgency, no pre-ticked boxes, no hidden costs.
  Donation and sponsorship asks must be plain.
- **Comparisons.** Factual, sourced, dated, and not disparaging. The comparison
  page must show where competitors win.

## 13. Timeline

**Days 0-30: measure and remove friction.**
- ~~Script the clean-room run that times install to first authenticated
  200.~~ Done for the clone path. The GitHub Packages path needs a token and
  stays unmeasured in CI.
- ~~Make the quickstart a CI-tested file.~~ Done.
- Consolidate the README caveats into one "Limits" section.
- ~~Decide on the distribution channel.~~ Decided: GitHub only (Packages and
  Releases).
- Learn: how long install and first request really take, and whether a
  stranger can complete the quickstart.

**Days 30-60: one structural fix and the agent probe.**
- ~~Attach the jar to every GitHub Release.~~ Done in 1.0.1.
- Add `llms.txt` and one `SKILL.md`. (A *contributor* skill now exists:
  `.claude/skills/growth-loop/SKILL.md` runs this plan's loop. The *user*
  skill for writing Volt apps is still open.)
- Run the five-prompt agent benchmark with and without the skill. Publish the
  results, including negative ones.
- Learn: whether the skill improves compile and test pass rates for
  agent-written code. If it does not, keep the docs and stop investing in the
  agent persona beyond that.

**Days 60-90: constraint work and first external test.**
- Build one DDD reference example.
- Publish the honest comparison page.
- Make one Java community post, only when a real example service exists.
- Learn: whether the quickstart converts external visitors, and which segment
  actually reads the docs. Decide whether opt-in telemetry is worth its legal
  cost.

**Months 6-12 (horizon, not commitments):**
- A second real-world case study.
- A Jackson `JsonCodec` adapter as a contributor entry point.
- A footprint benchmark, only if the size target is met or the claim is dropped.
- Target outcome (*estimate*): a measurable rise in weekly active projects from
  a clean-room baseline. No star or download target before then.

## 14. Keep these working

- The zero-dependency core and the "not for edge workloads" statement.
- The fluent API and the `Volt.port(...)` one-liner.
- `VoltTest` and socket-free testing.
- Auth as a route option, with keys kept out of error messages.
- The honest "Current scope" section in the main README.

## 15. Open questions for the maintainer

1. **Telemetry.** Is any opt-in usage signal acceptable, and with what consent
   flow? Without it, the north star is a proxy only.
2. **Distribution.** *Answered 2026-12-06:* GitHub only, GitHub Packages and
   GitHub Releases. Maven Central is out of scope.
3. **Primary audience.** Internal tools and teaching, or external product
   adoption? The answer changes the channel plan.
4. **DDD.** Should Volt carry DDD primitives, or only document a layering
   pattern? Primitives widen the scope beyond the stated aims.
5. **Security wording.** "Secure by default" overstates the current README's
   own limits. Which wording is acceptable?
6. **Benchmarks.** Will you publish benchmarks before the footprint targets are
   met, including unflattering results?
7. **Agent skill ownership.** Who maintains `SKILL.md` and `llms.txt` as the API
   changes?
8. **Docs hosting.** Where do the docs live? Agent-fetch measurement needs
   access logs from the host.
9. **Rate limiting.** Is an in-memory, per-instance limiter acceptable, keyed
   by something the application chooses (for example an API key or account
   rather than the client IP, which is personal data under section 12)? Two
   growth-loop runs ranked it near the top and skipped it for this decision.

## 16. Sources

- [javalin.io](https://javalin.io/) and [Javalin 7 announcement](https://javalin.io/news/javalin-7.0.0-stable.html)
- [Star History: Javalin](https://www.star-history.com/javalin/javalin)
- [jooby.io](https://jooby.io) and [Jooby 4.5.2 mirror](https://sourceforge.net/projects/jooby.mirror/files/v4.5.2/)
- [sparkjava.com](https://sparkjava.com/)
- [helidon.io](https://helidon.io/)
- [Spring Boot 4.0 release notes](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Release-Notes)
- [Vaadin: most popular Java frameworks 2026](https://vaadin.com/blog/most-popular-java-frameworks-2026)
- [Quarkus 4.0 release](https://quarkus.io/blog/quarkus-4-0-released/)
- [Libhunt: Quarkus vs Micronaut](https://www.libhunt.com/compare-quarkus-vs-micronaut-core)
- [InfoWorld: Java microframeworks](https://www.infoworld.com/article/4066620/the-best-java-microframeworks-to-learn-now.html)
- [Ktor 3.6.0](https://blog.jetbrains.com/ktor/2026/09/18/ktor-3-6-0-is-now-available/)
- [Ahrefs: llms.txt study](https://www.ahrefs.com/blog/llmstxt-study/)
