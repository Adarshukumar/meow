# GlassBrowser

A headless browser built **entirely on `curl_cffi`**. No Selenium, no Playwright,
no WebDriver, no Chrome DevTools Protocol, no browser binary.

You give it a URL. It loads the page the way a browser does — follows redirects,
runs the cookie jar, parses the HTML, fetches every sub-resource — and **records
every byte that crosses the wire** to the console and to a structured JSON file.

```
python -m glassbrowser https://example.com
```

---

## Why it exists

Ordinary HTTP clients (`requests`, `httpx`) get blocked by anti-bot systems at the
TLS handshake, before a single header is read. `curl_cffi` solves that by replaying a
real browser's TLS/JA3/HTTP2 fingerprint.

GlassBrowser puts a **browser engine** on top of that, plus a **network tap** that
sees everything: every redirect hop, every sub-resource, every header curl actually
sent, every timing from libcurl, every WebSocket frame in both directions.

It is deliberately small — three source files, no dependencies beyond `curl_cffi`.

---

## Install

```sh
pip install curl_cffi
```

Then drop the `glassbrowser/` directory next to your code, or clone this repo.

---

## Quick start

```sh
# full page load, capture everything
python -m glassbrowser https://example.com -o capture.json

# recurse into iframes, also grab robots.txt
python -m glassbrowser https://example.com --depth 2 --robots

# pretend to be Safari instead of Chrome
python -m glassbrowser https://example.com --impersonate safari

# submit a discovered form
python -m glassbrowser https://site.test --submit-form 0 --data "user=me&pass=x"

# fire your own requests, like page JS would
python -m glassbrowser https://site.test --xhr POST /api/v1/login --json '{"u":"a"}'
python -m glassbrowser https://site.test --xhr DELETE /api/v1/items/9

# sit on a discovered WebSocket and record every frame
python -m glassbrowser https://site.test --ws 5
```

### As a library

```python
import asyncio
from glassbrowser import GlassBrowser, Recorder

async def main():
    rec = Recorder()
    async with GlassBrowser(recorder=rec, impersonate="chrome") as b:
        page = await b.navigate("https://example.com")
        print(page["title"], len(page["forms"]), len(page["endpoints"]))
        await b.submit_form(0, {"username": "alice"})
        await b.xhr("POST", "/api/v1/orders", json={"item": "book"})
        await b.capture_websocket("wss://site.test/stream", seconds=5)
        rec.write_json("capture.json", {"page": b.page})

asyncio.run(main())
```

---

## What it captures

For **every** transaction:

| Group | Fields |
|---|---|
| identity | `id`, `kind`, `initiator`, `method`, `url`, `final_url` |
| request | every header curl actually sent, cookies from the jar, body (form or JSON), body size |
| response | status, reason, all headers, `Set-Cookie`, body, sha256, content-type, size |
| timings | `dns_ms`, `connect_ms`, `tls_ms`, `ttfb_ms`, `download_ms`, `total_ms` (straight from libcurl) |
| network | remote/local IP+port, HTTP version, TLS verification, TCP connection count, download speed |
| redirects | every hop with `from`, `to`, `status`, `elapsed_ms` |
| websocket | every frame in both directions with flags (`TEXT`/`BINARY`/…) and timestamp |

Plus a `page` section with discovered **forms** (with fields), **links**, **XHR
endpoints** mined out of inline and external JS, **WebSocket URLs**, and every
**sub-resource** with the tag that referenced it.

---

## What makes it behave like a browser

- **Redirect chains** followed manually, so each hop is recorded individually.
  `303` always downgrades to `GET`; `301`/`302` downgrade `POST` → `GET`.
- **Sub-resource discovery** from `link`, `script`, `img` (incl. `srcset` and
  `data-src`), `iframe`, `source`, `video`, `audio`, `embed`, `object`, `track`.
- **CSS `url()`** assets — including fonts and images inside *external* stylesheets,
  which requires a second fetch pass.
- **`<meta http-equiv="refresh">`** followed.
- **iframe recursion** to `--depth` N, reusing already-downloaded frame bodies.
- **Auto `/favicon.ico`** request when the page declares no icon, because browsers do.
- **Real cookie jar** — cookies set by one response are sent on the next,
  matched by domain and path.
- **Concurrent** sub-resource fetching with a semaphore (`--concurrency`).
- **De-duplication** so a URL is fetched once.
- **gzip/br/zstd** decoded transparently by libcurl.

---

## The interesting problem: real request headers

`curl_cffi`'s `Response.request.headers` only echoes what *you* passed. The
browser-like defaults that the fingerprint injects (`User-Agent`, `sec-ch-ua`,
`Priority`, `Accept-Language`, …) live inside compiled libcurl and are never
surfaced through the Python API.

GlassBrowser captures them properly, using libcurl's debug callback
(`CURLINFO_HEADER_OUT`, which requires `VERBOSE` + `DEBUGFUNCTION` set at
**Session** level). It probes once per profile and reuses the result, then merges
per-request with your overrides and the cookies the jar would send.

Header **casing is preserved** — Safari and HTTP/2 lowercase header names, and that
casing is part of the fingerprint. Read headers case-insensitively.

---

## Options

```
capture
  -o, --out PATH          JSON capture path (default captures/<host>-<ts>.json)
  --body-limit N          max stored body chars (default 262144)
  --no-bodies             metadata only
  --binary-bodies         store binary bodies base64-encoded
  --no-waterfall          skip the console waterfall

browser
  --impersonate TARGET    chrome (default), safari, firefox144, chrome142, ...
  --timeout SECONDS       per-request timeout
  --max-redirects N       default 15
  --max-resources N       default 150
  --concurrency N         default 12
  --depth N               iframe recursion depth, default 1
  --same-origin           only fetch same-origin sub-resources
  --no-favicon            skip the automatic /favicon.ico
  --robots                also request /robots.txt
  --proxy URL             proxy for http/https/ws/wss
  --insecure              skip TLS verification
  -H Name:Value           extra header (repeatable)

actions
  --submit-form INDEX     submit a discovered form
  --data PAYLOAD          form body (a=b&c=d)
  --json PAYLOAD          JSON body
  --xhr METHOD URL        fire an arbitrary request
  --ws SECONDS            capture WebSocket frames
  --ws-url URL            explicit WebSocket URL
  --ws-send MESSAGE       message to send on the socket
```

---

## JSON output

```jsonc
{
  "format": "glassbrowser.capture/1",
  "capture":   { "id", "target_url", "impersonate", "user_agent", "generated_at" },
  "summary":   { "total_transactions", "by_method", "by_kind", "by_status",
                 "bytes_downloaded", "slowest_requests", "wall_clock_ms", ... },
  "waterfall": [ { "id", "bar", "total_ms" } ],
  "transactions": [ /* full detail, see above */ ],
  "page":      { "title", "forms", "links", "endpoints", "websockets",
                 "resources", "documents", "cookies" },
  "console":   [ { "t_s", "channel", "message" } ]
}
```

---

## Layout

```
glassbrowser/
├── browser.py    the engine: navigation, parsing, fetching, forms, WebSockets
├── recorder.py   the capture: transactions, console rendering, JSON export
├── cli.py        command line
├── __init__.py
└── __main__.py   so `python -m glassbrowser` works

devsite/
├── testsite.py       a deliberately rich local site used for testing
└── test_capture.py   161-assertion verification suite
```

---

## Testing

Start the test site, then run the suite:

```sh
python devsite/testsite.py &          # listens on 127.0.0.1:8899
python devsite/test_capture.py        # 161 assertions
```

It covers redirect chains, `POST`→`GET` downgrade, every sub-resource kind, CSS
`url()` extraction from inline *and* external sheets, JS endpoint mining, form
discovery and submission (GET and POST), arbitrary XHR verbs, JSON vs form bodies,
WebSocket capture including binary frames, cookies, 404/500, timeouts, connection
refused, libcurl timings, body truncation and binary handling, `--same-origin`,
`--max-resources`, `--depth`, `--robots`, `--no-favicon`, meta refresh, iframe
recursion, multiple `--impersonate` targets, non-HTML documents, and the full JSON
document shape.

---

## Limits — be honest about these

- **No JavaScript execution.** GlassBrowser fetches and parses; it does not run
  scripts. Endpoints and WebSocket URLs are *discovered* by scanning JS text, not
  by executing it. Client-rendered SPAs will show an empty shell.
- **No rendering, no layout, no screenshots.** It is a network instrument, not a
  pixel engine.
- **No DOM API.** You get parsed references and captured traffic, not a live tree.
- **Discovered endpoints are not auto-fetched** by default — that would be
  indistinguishable from probing. Use `--xhr` to fire them deliberately.
