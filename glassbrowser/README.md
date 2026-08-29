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

---

## Flow engine — replaying what the page's JavaScript would have done

`glassbrowser` does not run JavaScript, so a JS-driven page shows up as static
resources only. That is exactly what happened on `perchance.org/imageapi`:

| | GlassBrowser | real Chrome HAR |
|---|---|---|
| transactions | 17 | 1162 |
| fetch/xhr | 0 | **770** |
| OPTIONS preflight | 0 | 22 |
| POST | 0 | 455 |

The missing 770 are not fetchable resources — they are the result of the page
*executing* a token chain. Reading that HAR showed the chain is entirely
**server-issued**, which means it can be replayed without a JS engine:

```
GET  perchance.org/api/getAccessCodeForAdPoweredStuff   -> adAccessCode (plain text, 64 hex)
GET  image-generation.perchance.org/api/verifyUser      -> {"status":"already_verified","userKey":"..."}
POST image-generation.perchance.org/api/generate?userKey=..&requestId=..&adAccessCode=..
     body: {"prompt":..,"seed":-1,"resolution":"512x768",...}  sent as text/plain;charset=UTF-8
GET  /api/getUserQueuePosition?userKey=..&requestId=..  (polled ~4.6s apart)
GET  /api/downloadTemporaryImage?t=v1.<imageToken>      -> the PNG
```

So the engine got two new commands.

### `learn` — infer a flow from a real Chrome HAR

```bash
python -m glassbrowser learn perchance.org.json -o flow.json
```

It finds **token producers** (a response body that is a bare token, or JSON whose
value reappears inside a later request's URL or body), rewrites those values as
`{tokenName}` placeholders, collapses repeated endpoints into polling steps, and
derives the poll interval from the recorded timestamps. Run against the 1162-entry
capture it produces 14 steps and recovers `userKey` and the ad-access-code
propagation on its own, with the real 4.64s / 5.18s / 5.83s cadences.

### `flow` — run a flow spec

```bash
python -m glassbrowser flow flows/perchance-image.flow.json \
    -v prompt="a cute booy" -v resolution=768x1024 \
    -o capture.json
```

A spec is a list of steps; each can `extract` values out of its response and
later steps interpolate them:

```json
{
  "id": "verifyUser",
  "url": "{host}/api/verifyUser?thread=0&__cacheBust={cachebust()}",
  "extract": { "userKey": "$.userKey" }
}
```

| template | meaning |
|---|---|
| `{name}` | a variable (from `vars`, `--var`, or a previous `extract`) |
| `{random()}` / `{cachebust()}` / `{requestId()}` | `Math.random()`-shaped value |
| `{timestamp()}` `{uuid()}` `{hex(64)}` | epoch ms, uuid4, random hex |

Extraction specs: `$.userKey` (dotted JSON path, `[0]` indices allowed), `text`
(whole body trimmed), `regex:PATTERN` (first capture group).

Polling: `"poll": {"until": "$.status == completed", "interval": 2, "max": 40}`.

A template that is *exactly* one variable keeps its JSON type, so `"seed": "{seed}"`
with `"seed": -1` in `vars` sends the number `-1`, not the string `"-1"`.

Every hop is captured through the normal recorder, so a flow run gives you the same
full transaction records — timings, fingerprints, headers, bodies, sha256 — as a
navigation.

### Verification status — what is and is not proven

**Proven (231 assertions, 0 failures):** the flow engine runs end-to-end against
`devsite/flowsite.py`, a mock that implements the exact perchance contract above
and **rejects with 403 any request whose token is missing or wrong**. A green run
therefore proves propagation really happened — `adAccessCode` and `userKey` are
extracted, injected into both the query string and the JSON body, the queue is
polled until it yields an `imageToken`, and the download returns PNG bytes.
Type preservation, poll-until, abort-on-error, JSON round-tripping and HAR
inference against the real 1162-entry capture are all covered.

**Not proven:** the flow was never executed against the live
`image-generation.perchance.org`. This sandbox has no outbound internet access —
`perchance.org` and `image-generation.perchance.org` both fail at TLS with
`SSL_ERROR_SYSCALL`, and nothing outside `api.github.com` is reachable. Run it on
your own machine:

```bash
pip install curl_cffi
python -m glassbrowser flow flows/perchance-image.flow.json -v prompt="a cute booy" -o out.json
```

Two things may need adjusting there. The recorded `generate` response body was not
stored in the HAR, so the `requestId` extract on that step is a guess — if the API
echoes the request id under another key, change `extract` accordingly. And
`downloadTemporaryImageViaProxy?t=…` uses a token whose origin was likewise not
captured; the spec targets `downloadTemporaryImage?t={imageToken}` instead, which
is the endpoint the queue response can actually supply.
