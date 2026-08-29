# curl_cffi — Deep Research

**Researched:** 2026-08-29
**Version installed & tested:** `curl_cffi 0.16.2` (latest release, published 2026-08-25)
**Bundled stack:** `libcurl/8.21.0-IMPERSONATE BoringSSL zlib/1.2.13 brotli/1.2.0 zstd/1.5.7 libidn2/2.3.7 nghttp2/1.63.0 ngtcp2/1.20.0 nghttp3/1.15.0`
**License:** MIT · **Min Python:** 3.10 (since v0.14)

Everything marked ✅ below was **executed and verified** in this sandbox against a local
aiohttp server (see `research/test_curl_cffi.py` — 100/100 assertions passed) or read
directly from the installed source at
`.venv-research/lib/python3.11/site-packages/curl_cffi/`.

---

## 1. What it is

`curl_cffi` is a Python binding for the [curl-impersonate fork](https://github.com/lexiforest/curl-impersonate),
bridged to Python via `cffi`. The whole point is one thing:

> **It can make your Python process perform a TLS handshake that is byte-for-byte
> indistinguishable from a real browser's.**

`requests`, `httpx` and `aiohttp` all use OpenSSL/Python's own TLS stack, which produces a
distinctive **JA3 fingerprint**. Anti-bot systems (Cloudflare, Akamai, DataDome, Kasada)
reject that fingerprint *during the handshake* — before your `User-Agent` header is ever
read. No amount of header spoofing fixes it, because the mismatch is below the HTTP layer.

curl-impersonate patches libcurl + BoringSSL to replay the exact cipher order, extension
order, GREASE values, curves, ALPS, cert-compression and HTTP/2 SETTINGS frame of a chosen
browser version.

### Repo facts (GitHub API, 2026-08-29) ✅

| | |
|---|---|
| Stars | **6,410** |
| Forks | 545 |
| Open issues | 69 |
| Created | 2022-03-10 |
| Last push | 2026-08-28 (yesterday — actively maintained) |
| Latest release | v0.16.2 (2026-08-25) |
| Release cadence | ~weekly betas, ~monthly stable |

### Feature matrix (from README)

| | requests | aiohttp | httpx | pycurl | **curl_cffi** |
|---|---|---|---|---|---|
| HTTP/2 | ❌ | ❌ | ✅ | ✅ | ✅ |
| HTTP/3 | ❌ | ❌ | ❌ | ☑️ | ✅ (v0.11.4+) |
| sync | ✅ | ❌ | ✅ | ✅ | ✅ |
| async | ❌ | ✅ | ✅ | ❌ | ✅ |
| WebSocket | ❌ | ✅ | ❌ | ❌ | ✅ |
| native retry | ❌ | ❌ | ❌ | ❌ | ✅ |
| fingerprints | ❌ | ❌ | ❌ | ❌ | ✅ |

---

## 2. Package layout (verified) ✅

```
curl_cffi/
├── __init__.py            107 L   public surface, __all__
├── _wrapper.abi3.so               compiled curl-impersonate + cffi bridge
├── curl.py                887 L   low-level Curl / CurlError / CurlMime
├── aio.py                 346 L   AsyncCurl (multi handle / event loop)
├── const.py               645 L   CurlOpt / CurlInfo / CurlECode / CurlWsFlag enums
├── fingerprints.py        685 L   Fingerprint dataclass, FingerprintManager
├── _asyncio_selector.py   344 L
├── requests/
│   ├── session.py        1655 L   Session / AsyncSession / BaseSession
│   ├── websockets.py     1934 L   WebSocket / AsyncWebSocket  ← biggest module
│   ├── utils.py          1039 L   set_curl_options, set_ja3_options, set_akamai_options
│   ├── models.py          408 L   Request / Response
│   ├── cookies.py         409 L   Cookies (MutableMapping) + CurlMorsel
│   ├── impersonate.py     389 L   BrowserType enum, ExtraFingerprints
│   ├── headers.py         349 L   Headers (httpx-derived)
│   ├── cache.py           418 L   CacheBackend / FileCacheBackend (HAR format)
│   ├── streams.py         222 L   body readers (file / iterable / async iterable)
│   └── exceptions.py      227 L
└── cli/                           the `curl-cffi` command
```

**11,452 lines of Python** plus one compiled `.so`. Notably `websockets.py` is the *largest*
module in the package — WebSocket support is not an afterthought.

---

## 3. Three API layers

### 3.1 `requests`-like (drop-in)

```python
from curl_cffi import requests
r = requests.get("https://tls.browserleaks.com/json", impersonate="chrome")
```

Top-level functions: `request, head, get, post, put, patch, delete, options`.
Verified ✅: `params` merges into the query string; `json=`/`data=`/`content=` all behave
as in `requests`; `impersonate="chrome"` injects a real Chrome UA
(`Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) ... Chrome/150.0.0.0 Safari/537.36`).

### 3.2 `Session` / `AsyncSession`

```python
async with AsyncSession(impersonate="chrome") as s:
    results = await asyncio.gather(*[s.get(u) for u in urls])   # verified ✅ x10
```

`AsyncSession` pools curl handles (`pop_curl` / `push_curl`) and drives them through
`AsyncCurl`'s multi interface.

### 3.3 Low-level `Curl`

Direct `setopt` / `perform` / `getinfo` over the C API, plus the `curl_options={CurlOpt.X: v}`
escape hatch on every high-level call. Verified ✅:
`curl_options={CurlOpt.USERAGENT: "MyCustomAgent/9.9"}` overrides the impersonated UA.

---

## 4. The impersonation system

### 4.1 Targets — 44 enum values, 38 built-in fingerprints ✅

```
chrome99  chrome100 chrome101 chrome104 chrome107 chrome110 chrome116
chrome119 chrome120 chrome123 chrome124 chrome131 chrome133a chrome136
chrome142 chrome145 chrome146 chrome150
chrome99_android chrome131_android
edge99 edge101
safari153 safari155 safari170 safari180 safari184 safari260 safari2601
safari172_ios safari180_ios safari184_ios safari260_ios
firefox133 firefox135 firefox144 firefox147
tor145
```

Only **4 targets ship HTTP/3 fingerprints** ✅: `chrome145`, `chrome146`, `chrome150`, `firefox147`.

**Gotcha** ✅: `impersonate="chrome"` works (libcurl resolves the alias), but
`get_fingerprint("chrome")` raises `KeyError: Fingerprint target not found`. The
`FingerprintManager` only accepts **versioned** names like `chrome142`.

### 4.2 Built-in `Fingerprint` objects are metadata-only ✅

For `get_fingerprint("chrome142")`, only these fields are populated:

```
client, client_version, os, os_version, http_version, tls_version, tls_key_shares_limit
```

Everything else — `tls_ciphers`, `headers`, `http2_settings`, `tls_extension_order`,
`ws_headers` — is **empty**. The real fingerprint data is compiled into `_wrapper.abi3.so`
and keyed by target name inside libcurl. **You cannot introspect the actual JA3 of a
built-in target from Python.**

`Fingerprint` becomes useful when you *build your own*, or load one from impersonate.pro.

### 4.3 Bring-your-own fingerprint strings ✅

Exact formats read out of `requests/utils.py`:

| Param | Format | Delimiter | Fields | Constraints (asserted in code) |
|---|---|---|---|---|
| `ja3` | `tls_version,ciphers,extensions,curves,curve_formats` | **comma** | 5 | TLS must be 1.2; `curve_formats` must be `0` |
| `akamai` | `settings\|window_update\|streams\|header_order` | **pipe** | 4 | forces `HTTP_VERSION=V2_0` |
| `perk` | `settings\|header_order\|quic_transport_parameters` | **pipe** | 3 | HTTP/3 |

Working examples verified ✅:

```python
ja3    = "771,4865-4866-4867-49195-49199,0-23-65281-10-11-35-16-5-13-18-51-45-43,29-23-24,0"
akamai = "1:65536;2:0;4:6291456;6:262144|15663105|0|m,a,s,p"
perk   = "1:65536;2:0|m,a,s,p|"
```

### 4.4 `ExtraFingerprints` — 15 knobs ✅

```python
ExtraFingerprints(
    tls_min_version, tls_grease, tls_permute_extensions,
    tls_cert_compression,        # Literal["zlib","brotli"] — a STRING, not a list
    tls_signature_algorithms, tls_delegated_credential, tls_record_size_limit,
    http2_stream_weight, http2_stream_exclusive, http2_no_priority,
    header_order, split_cookies, form_boundary,
    http3_sig_hash_algs, http3_tls_extension_order,
)
```

Also accepted as a plain dict: `extra_fp={"tls_grease": True}` ✅.

### 4.5 Fingerprint updates (v0.15.1+)

```sh
curl-cffi list      # show local + native fingerprints
curl-cffi update    # pull latest from impersonate.pro (Safari/Chrome/Firefox free)
curl-cffi config    # set API key for the Pro set
```

Config dir ✅: `~/.config/impersonate/` (`config.json` + `fingerprints.json`).
Currently 38 built-ins, 0 downloaded, no API key configured.

---

## 5. WebSocket support (two full implementations)

### 5.1 Sync `WebSocket` — callback style, modelled on `websocket-client`

```python
ws = WebSocket(on_open=..., on_message=..., on_error=..., on_close=..., on_data=...)
ws.run_forever(url, impersonate="chrome", headers={...}, timeout=30)
```

`connect()` accepts the **full network parameter set** — `impersonate`, `ja3`, `akamai`,
`perk`, `extra_fp`, `proxies`, `proxy_auth`, `cert`, `interface`, `http_version`,
`curl_options`, etc. Under the hood it sets `CURLOPT_CONNECT_ONLY=2` and performs.

Methods: `connect`, `run_forever`, `recv`, `recv_fragment`, `recv_str`, `recv_json`,
`send`, `send_binary`, `send_bytes`, `send_str`, `send_json`, `ping`, `close`, `terminate`.
Also supports `for msg in ws:` (stops on a CLOSE frame) ✅.

Frame flags verified ✅: `CurlWsFlag.TEXT == 1`, `CurlWsFlag.BINARY == 2`, plus `CONT`,
`PING`, `PONG`, `CLOSE`.

**`WsCloseCode`** enum: OK 1000, GOING_AWAY 1001, … UNAUTHORIZED 3000, FORBIDDEN 3003,
TIMEOUT 3008.

### 5.2 `AsyncWebSocket` — the recommended one

Reached via `AsyncSession.ws_connect(url, ...)`, which returns an `AsyncWebSocketContext`
usable as `async with`.

It has a **background I/O architecture**: a `_read_loop` task fills a receive queue, a
`_write_loop` task drains a send queue. Sends are non-blocking until the queue is full.

Tunables on `ws_connect` (all verified present in the signature):

| Param | Default | Purpose |
|---|---|---|
| `recv_queue_size` | 128 | backpressure on incoming |
| `send_queue_size` | 128 | backpressure on outgoing |
| `max_send_batch_size` | 64 | frames per write syscall |
| `coalesce_frames` | False | merge small frames |
| `ws_retry` | None | `WebSocketRetryStrategy` for failed receives |
| `recv_time_slice` | 0.01 | seconds per read slice |
| `send_time_slice` | 0.005 | seconds per write slice |
| `max_message_size` | 4 MiB | frame limit |
| `drain_on_error` | False | flush before failing |
| `block_on_recv_queue_full` | True | block vs drop |

Verified ✅: `send_str` → `recv_str` round-trip, `send_json`, `send_queue_size` property,
`is_alive()`, `closed` flag, graceful close on `async with` exit.

**Concurrent `recv()` from multiple tasks is supported** — messages are distributed to
waiters in FIFO order (unusual; most libraries allow a single consumer).

### 5.3 `WebSocketRetryStrategy`

```python
@dataclass
class WebSocketRetryStrategy:
    retry: bool = False
    delay: float = 0.3
    count: int = 3
    codes: set[CurlECode] = {CurlECode.RECV_ERROR}
```

Backoff: `delay * 2^(count-1) ± 10%` jitter.

---

## 6. Verified gotchas (these bit me; they will bite you)

These are **real behaviour**, each reproduced by a passing/failing assertion in
`research/test_curl_cffi.py`:

1. **`on_close` does NOT fire on client-initiated `ws.close()`.** ✅
   `close()` sends the CLOSE frame then *immediately* calls `terminate()`
   (`curl_easy_cleanup`), killing `run_forever`'s read loop before it can process the frame.
   **Server-initiated** close *does* fire `on_close` with `(1000, "")`.
   → If your code relies on `on_close` to detect its own shutdown, it will hang.

2. **`is_alive()` is a METHOD on `AsyncWebSocket`, but `send_queue_size` is a PROPERTY.** ✅
   `ws.is_alive` is always truthy (it's a bound method). You must call `ws.is_alive()`.

3. **`retry` and `raise_for_status` are SESSION-level params, not per-request.** ✅
   `requests.get(url, retry=3)` → `TypeError: unexpected keyword argument 'retry'`.
   Confirmed in `session.py:238/268`; `Session.request()` has no `retry` parameter.
   (GitHub issue **#781** is an open request to support status-code-based retry.)

4. **Retry only catches `RequestException`.** ✅ 5xx *is* retried **only if**
   `raise_for_status=True` too, because `HTTPError` subclasses `RequestException`.
   Without it, a 503 returns normally and no retry happens (verified: 0.00s).
   Timings matched `_retry_delay` exactly: linear = 0.60s (0.1+0.2+0.3),
   exponential = 0.70s (0.1+0.2+0.4).

5. **`Response` is NOT a context manager.** ✅
   `with requests.get(url, stream=True) as r:` → `TypeError`.
   Use `session.stream("GET", url)` (a `@contextmanager` generator).

6. **`iter_content(chunk_size=N)` ignores `N`** and emits `CurlCffiWarning`. ✅
   libcurl decides chunk boundaries. Verified: asked for 8, got sizes `[14, 15]`.

7. **`iter_content(decode_unicode=True)` raises `NotImplementedError`.** ✅
   So does `iter_lines(decode_unicode=True)`. Streams are **bytes only** — decode yourself.

8. **`r.http_version` is the raw `CURLINFO_HTTP_VERSION` int, not a string.** ✅
   `1`=HTTP/1.0, `2`=HTTP/1.1, `3`=HTTP/2, `4`=HTTP/3.
   Note `CurlHttpVersion.V2_0 == 3` on the *request* side, and `3` also means HTTP/2 on the
   *response* side — same numbering, but `V3 == 30` vs response `4`. Easy to misread.

9. **`Cookies` has no `.save()` / `.load()`.** ✅ Persistence is
   `pickle.dump(session.cookies.jar._cookies, f)` then
   `session.cookies.jar._cookies.update(pickle.load(f))`.
   Native `cookies.txt` support is still a documented TODO.

10. **`curl_infos` returns raw curl types — strings come back as `bytes`.** ✅
    `r.infos[CurlInfo.PRIMARY_IP]` → `b'127.0.0.1'`. Use `r.primary_ip` (already `str`) instead.

11. **`FileCacheBackend` requires keyword-only `expires: timedelta`**, and the directory
    param is `path`, not `directory`. ✅ Cache files are **HAR format**
    (`{"log": {"version","creator","entries"}}`), not a `Response` dump. Only `GET` is
    cached by default.

12. **`ExtraFingerprints.tls_cert_compression` is a single string**, not a list ✅ —
    `Literal["zlib","brotli"]`.

---

## 7. Session / request parameter reference

**Session-level only** (`BaseSessionParams`):
`base_url`, `trust_env`, `retry`, `raise_for_status`, `cache`, `curl_infos`,
`response_class`, `default_encoding`, `debug`, `discard_cookies`.

**Per-request** (`StreamRequestParams`):
`params`, `data`, `content`, `json`, `headers`, `cookies`, `files`, `auth`, `timeout`,
`allow_redirects`, `max_redirects`, `proxies`, `proxy`, `proxy_auth`, `verify`, `referer`,
`accept_encoding`, `content_callback`, `impersonate`, `ja3`, `akamai`, `perk`, `extra_fp`,
`default_headers`, `quote`, `http_version`, `interface`, `doh_url`, `cert`,
`max_recv_speed`, `multipart`, `discard_cookies`, `curl_options`, `stream`.

**`ProxySpec`** ✅ supports per-scheme keys including WebSocket:
`{"all", "http", "https", "ws", "wss"}` — so `wss://` can use a different proxy than HTTPS.
Note: for WebSockets you must set the **`wss`** key (or `$wss_proxy` env var);
`$https_proxy` will not apply.

**`Response`** exposes: `url, content, text, json(), status_code, reason, ok, headers,
cookies, elapsed, encoding, charset, primary_ip, primary_port, local_ip, local_port,
charset_encoding, default_encoding, redirect_count, redirect_url, http_version, history,
download_size, upload_size, header_size, request_size, response_size, infos, curl`.

**Exceptions** (18 types) ✅ — all under `RequestException → CurlError → OSError`:
`HTTPError, Timeout, ConnectTimeout, ReadTimeout, SSLError, CookieConflict, SessionClosed,
TooManyRedirects, ProxyError, URLRequired, InvalidJSONError, UnrewindableBodyError,
InterfaceError`, plus WS-specific `WebSocketError, WebSocketClosed, WebSocketTimeout`.

---

## 8. The `curl-cffi` CLI (new in v0.15)

Verified working ✅ against a local server:

```sh
curl-cffi get  http://host/path?x=1 "X-Demo:yes"     # httpie-style request items
curl-cffi post http://host/path  field=value  k:=42  # k:=42 → JSON body {"k": 42}
curl-cffi run  file.http                             # or a .har file
curl-cffi doctor                                     # diagnostics dump
curl-cffi list | update | config                     # fingerprints
```

Request-item syntax: `Header:Value`, `param==value`, `field=value`, `field:=json`,
`@file` (upload), `+key=value` (cookie).

`doctor` output ✅:
```
curl_cffi: 0.16.2
libcurl: libcurl/8.21.0-IMPERSONATE BoringSSL ... nghttp3/1.15.0
api_root: https://api.impersonate.pro/v1
config_path: /home/user/.config/impersonate/config.json
fingerprint_count: 38
```

The CLI also ships an **agent skill** (`skills/imp-fetch/SKILL.md`) so coding agents can use
it as a `web_fetch` replacement.

---

## 9. Ecosystem & real-world use

**Official integrations:**
- Scrapy: `scrapy-curl-cffi`, `scrapy-impersonate`, `scrapy-fingerprint`
- As a `requests` adapter: `el1s7/curl-adapter`
- As an `httpx` transport: `vgavro/httpx-curl-cffi`
- eventlet/gevent support via `thread_type=`
- Captcha resolvers: YesCaptcha

**Dominant use cases:**
1. **Anti-bot bypass for scraping** — the overwhelmingly common case. E-commerce catalogs,
   pricing pages, listing data gated on TLS fingerprint alone.
2. **Real-time WebSocket data** — crypto market data (the official examples use
   `wss://api.gemini.com` and `wss://ws-feed.exchange.coinbase.com`), live sports, chat.
3. **Impersonating non-browser clients** — mobile apps, specific API clients, via `ja3=`/`akamai=`.
4. **Performance** — on par with aiohttp/pycurl, faster than requests/httpx.
5. **HTTP/3 clients** — one of very few Python options.

**Where it stops** (consistent across every source):
- ❌ **No JavaScript engine.** Cloudflare Turnstile, `cf_clearance`, Akamai sensor data,
  DataDome payloads all require real JS execution.
- ❌ **No behavioural fingerprinting defence** (mouse movement, scroll velocity).
- ❌ **Does not record redirect history** the way `requests` does.
- ⚠️ TLS impersonation and IP reputation are **separate problems** — a perfect fingerprint
  from a datacenter IP still gets blocked.

**Open issues worth knowing** (top by comments):
`#722`/`#598` PowerPC builds, `#601` TLS `OPENSSL_internal:invalid library`,
`#438` `response.raw` support, `#842` HTTP/3 over UDP SOCKS5, `#414` cookies with leading
quotes get mangled, `#815` custom JA3 broken in 0.16.0b2, `#596` WS `invalid reserved bits: 40`,
`#597` responses occasionally truncated with status 200 and no exception,
`#730` security hardening, `#735` TCP fingerprints.

---

## 10. Sources

- Docs: https://curl-cffi.readthedocs.io/en/latest/ (index, websockets, cookies, fingerprints, impersonate, advanced)
- Repo: https://github.com/lexiforest/curl_cffi (README, `examples/`, `benchmark/`, `skills/`)
- curl-impersonate: https://github.com/lexiforest/curl-impersonate
- Installed source: `curl_cffi 0.16.2` in `.venv-research/`
- Third-party guides: ScrapingBee, Bright Data, Datahut, ITNext (all consistent on the
  "no JS engine" boundary)
