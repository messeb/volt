# Volt documentation

[← Back to the README](../README.md)

Guides for building HTTP services with Volt, one topic per page. Every guide
starts with a short example, links its neighbours, and ends with "See also".
Read them in order for a tour, or jump to what you need.

## Start here

| Guide | What you learn |
| --- | --- |
| [Getting started](getting-started.md) | Install, create an app, run the quick start, read configuration from the environment |

## Building an API

| Guide | What you learn |
| --- | --- |
| [Routing and request data](routing.md) | Routes, path parameters, wildcards, groups, query, headers, forms, bodies, typed numbers, limits, trailing slashes |
| [JSON](json.md) | The built-in codec, strict decoding, bringing Jackson or Gson |
| [Responses](responses.md) | `text`, `html`, `json`, `bytes`, streamed bodies, redirects, downloads, content negotiation |
| [Middleware](middleware.md) | `before` and `after` filters, short-circuiting, route options |
| [Errors](errors.md) | HTTP exceptions, exception mappers, what an error response keeps |

## Protecting it

| Guide | What you learn |
| --- | --- |
| [Authentication](authentication.md) | API keys, bearer tokens, query keys, public routes |
| [CORS](cors.md) | Cross-origin policies and preflights |
| [Cookies](cookies.md) | Reading, setting, and clearing cookies with safe defaults |
| [Security](security.md) | Volt's defaults at a glance, security headers, what stays your job |

## Serving and speeding up

| Guide | What you learn |
| --- | --- |
| [Static files](static-files.md) | Directories and class path resources, traversal protection |
| [Compression](compression.md) | Gzip for dynamic responses and static files |
| [ETags and 304](etags.md) | Conditional requests for polling clients |

## Running it

| Guide | What you learn |
| --- | --- |
| [Observability](observability.md) | Request logs and request IDs |
| [Testing](testing.md) | `VoltTest`, socket-free tests |
| [Lifecycle](lifecycle.md) | Start, stop, graceful shutdown, virtual threads |

## Project

- [Changelog](../CHANGELOG.md): what changed in each release.
- [Contributing](../CONTRIBUTING.md): how to propose and ship a change.
- [Security policy](../SECURITY.md): how to report a vulnerability.
- [Growth plan](growth-hacking/README.md): where Volt is heading and why.
