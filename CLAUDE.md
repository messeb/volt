# CLAUDE.md

Guidance for Claude and other coding agents working in this repository. Read
`CONTRIBUTING.md` for the full contributor rules; this file is the short,
agent-oriented version and adds what agents have learned the hard way.

## What Volt is

A small HTTP framework for JDK 21+ with an Express-like fluent API, built on
`com.sun.net.httpserver` and virtual threads. Package `net.messeb.volt`, entry
point `Volt` (`Volt.create()`, `Volt.create(port)`, `Volt.port(port)`).

Non-negotiable design rules:

- **No mandatory runtime dependencies.** The core uses only the JDK. JUnit is
  test scope. Do not add a dependency to `pom.xml` without the maintainer.
- No annotations, dependency injection, classpath scanning, or async public API.
- Validate input at public and HTTP boundaries; return explicit errors.
- Never log or echo credentials, and never put internal exception details in
  responses. Request logs leave out query strings, headers, and client IPs.
- `Context` is request-confined. Shared handlers, codecs, options, and sinks
  must be thread-safe.
- Configuration setters on `Volt` follow one pattern: validate, then
  `synchronized (lifecycleLock) { requireNew("..."); ... }`, so they throw
  `IllegalStateException` after `start()`.

## Build and check

```bash
mvn --batch-mode verify
```

```bash
scripts/quickstart-check.sh
```

```bash
scripts/docs-check.sh
```

- `verify` compiles and runs all tests (JUnit Jupiter). Stack traces in the
  output come from tests that throw on purpose; read the exit code and
  `target/surefire-reports/*.txt`, not the log noise.
- `quickstart-check.sh` checks that the README quick start equals
  `examples/QuickStart.java` (between the `quickstart:example` markers), runs
  it, and checks the documented responses. Run it whenever you touch the README
  quick start or `examples/`.
- `docs-check.sh` checks every relative link and `#anchor` in `README.md` and
  `docs/`, and the guide structure below. CI runs it in the `verify` job. Run
  it whenever you touch Markdown.

## Code layout

- `src/main/java/net/messeb/volt/` - the whole library. `Volt.java` holds
  configuration, routing, dispatch (`processExchange`), and lifecycle.
  `Context.java` is the per-request API. `VoltTest.java` is the socket-free
  test client.
- `src/test/java/net/messeb/volt/` - one test class per feature
  (`CorsTest`, `RequestLogTest`, ...) plus integration tests.
- `examples/` - single-file programs run with `java -cp target/classes File.java`.
  The JDK source launcher runs the first top-level type, so the class with
  `main` must come first (nest records inside it).
- `docs/` - the user guides, one topic per file, indexed by `docs/README.md`
  (see "Documentation" below). `docs/assets/` holds the README banner.
- `docs/growth-hacking/README.md` - the growth plan (see below).

## Tests

- Prefer `VoltTest.request(app)` with `Volt.port(0).shutdownHook(false)`.
  `VoltTest` runs `processExchange` to the end before returning, so anything
  recorded after the response (like request logs) is already visible.
- Over a real socket the client can see the response before post-response work
  finishes: poll with a timeout (for example a `LinkedBlockingQueue`).
- For each feature, show the tests can fail: disable the core line once and
  confirm the tests go red, then restore it.
- Security, lifecycle, routing, and concurrency changes need regression tests.

## Documentation

`README.md` is the landing page; the details live in guides under `docs/`.
Keep it that way:

- **README.md** holds only: the banner and pitch, the hello-world snippet, the
  quick start (between the `quickstart:example` markers, checked by
  `quickstart-check.sh`), the feature grid (one card per area, each linking its
  guide), the tour, install (the Maven `<version>` and the `release-download`
  block, which the Release workflow stamps), the socket-free test teaser, "Why
  Volt", the documentation map, "Current scope", and the project links. Do not
  add feature sections to the README.
- **One guide per topic** in `docs/<topic>.md` (lowercase, hyphenated). Each
  guide follows the same shape:
  1. `# Title`, then the breadcrumb `[Docs](README.md) › **Title**`.
  2. A one-line summary and a short, compiling example first.
  3. Reference sections (`##`), tables for API lists, then `## See also` with
     links to related guides.
  4. A closing `---` and the navigation line
     `← [Previous](prev.md) · [Docs index](README.md) · [Next](next.md) →`.
     The reading order is the order of `docs/README.md`; update both neighbours
     when you insert a guide.
- **A new feature** goes into the guide it belongs to (a new `##` section plus
  a row in the guide's API table if it has one) and a `CHANGELOG.md` entry. If
  it opens a new area, create a guide, add it to `docs/README.md` with a
  one-line description, to the README documentation map, and, if it is a
  headline feature, to the README feature grid. Update the
  [security overview](docs/security.md) table when the feature has a security
  default.
- **No versions in `docs/`.** Only `README.md` is stamped by the Release
  workflow; guides say `X.Y.Z` or link to the README install section.
- Link with relative paths (`routing.md#limits`, `../README.md#-install`);
  `docs-check.sh` fails on missing files and anchors. README headings start
  with an emoji, so their anchors start with `-` (`#-quick-start`).
- Code examples must compile against the current API. Check new or changed
  snippets with `javac -cp target/classes` before you commit.
- Never claim "secure by default" (open maintainer question, section 15 of
  the growth plan) and never add unsourced claims about competitors.

## Workflow conventions (enforced by CI)

1. Open an issue first.
2. Branch `feat/{issue}-{slug}` or `fix/{issue}-{slug}` (docs and maintenance
   are `fix/` or `feat/`). The `conventions` job rejects other names, so agent
   session branches (`claude/...`) cannot pass it. Use the issue branch.
3. The PR body contains `Closes #{issue}` and follows
   `.github/PULL_REQUEST_TEMPLATE.md`. Label it (`enhancement`, `bug`,
   `documentation`, `ci`, `dependencies`, `refactor`, `breaking-change`); the
   labels drive the release notes.
4. Update `CHANGELOG.md` under `[Unreleased]` for user-visible changes, and
   the matching guide in `docs/` (see "Documentation").
5. Conventional commit titles: `feat(scope): ...`, `fix(ci): ...`,
   `docs(growth): ...`.
6. Merge feature PRs as **squash**. Merge release back-merge PRs
   (`chore(release): X.Y.Z`) with a **merge commit**, or the tag falls off
   `main`'s history.

CI (`.github/workflows/pr.yml`): `conventions`, `verify` (build and test on
Java 21), and `quickstart` (README quick start in a clean
`maven:3.9-eclipse-temurin-21` container). On pushes to `main` only `verify`
runs, to seed the Maven cache. If a job fails with Maven Central `429 Too Many
Requests`, it is infrastructure, not code: say so on the PR and ask the
maintainer to re-run it.

## Releases

Distribution is **GitHub only**: GitHub Packages for Maven and Gradle, and the
jar plus `.sha256` attached to each GitHub Release for token-free downloads.
Maven Central is out of scope (maintainer decision, 2026-12-06).

Version by semver from what changed since the last tag: breaking public API is
major, new public API is minor, fixes, docs, CI, and distribution changes are
patch.

Agent sessions cannot use `workflow_dispatch` (HTTP 403: the GitHub App lacks
Actions write). Start releases with `repository_dispatch` instead:

```bash
gh api repos/messeb/volt/dispatches -f event_type=prepare-release -f 'client_payload[version]=X.Y.Z'
```

Wait until Prepare Release has created `release/X.Y.Z` and the PR pipeline has
published `X.Y.Z-rc`, then:

```bash
gh api repos/messeb/volt/dispatches -f event_type=release -f 'client_payload[version]=X.Y.Z'
```

The Release workflow stamps `CHANGELOG.md` and the README versions, publishes,
tags `vX.Y.Z`, creates the GitHub Release with the assets, and opens the
back-merge PR. Merge it with a merge commit, then download the release jar
without credentials and run it to verify.

Merge a PR with the head SHA it was checked at (squash for features, `merge`
for release back-merge PRs):

```bash
gh api -X PUT repos/messeb/volt/pulls/N/merge -f merge_method=squash -f sha=FULL_HEAD_SHA
```

Use these exact command forms. If the maintainer adds permission allow rules
for unattended runs (the scheduled growth loop), they are written against these
forms. Agents never edit permission settings themselves.

Agent sessions also cannot delete branches or re-run jobs. Leftover
`release/X.Y.Z` branches whose `vX.Y.Z` tag exists no longer block Prepare
Release.

## Growth plan

`docs/growth-hacking/README.md` is the strategy: positioning, competitors,
ICE-ranked ideas (section 11), timeline, open questions, and a **Progress**
section at the top (most recent first). Every shipped change that moves the
plan gets a Progress entry: what shipped, what it taught, the version, and
what is next. Mark unverified figures as *unverified* and date every source.
The repeatable loop (research, pick, implement, release, record) is the
`growth-loop` skill in `.claude/skills/growth-loop/SKILL.md`.

Never merge or release a PR you cannot trust. Unattended runs resume only PRs
whose head repository is `messeb/volt` and whose author is `messeb`, or that
carry an `agent-resume` label `messeb` applied. Report any other `feat/`,
`fix/`, or release PR as a blocker (phase 0 of the skill). A fork PR can use any
branch name.

Never fake social proof (stars, reviews, testimonials), and respect the DE/EU
constraints in section 12 of the plan.
