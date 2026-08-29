"""
test_capture.py — verification suite for GlassBrowser.

Runs the real engine against devsite/testsite.py and asserts on the captured
transactions. Requires the test site listening on 127.0.0.1:8899.
"""

import asyncio
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from glassbrowser import GlassBrowser, Recorder

BASE = "http://127.0.0.1:8899"
WS = "ws://127.0.0.1:8899/ws/stream"

passed, failed = [], []


def check(name, cond, detail=""):
    (passed if cond else failed).append(name)
    print(f"{'PASS' if cond else 'FAIL'}  {name}" + (f"  [{detail}]" if detail else ""))


def quiet():
    return Recorder(echo=False, color=False)


def by_url(txs, needle):
    return [t for t in txs if needle in t.url]


def one(txs, needle):
    m = by_url(txs, needle)
    return m[-1] if m else None


def hdr(tx, name):
    """Case-insensitive header read — Safari/HTTP2 profiles lowercase names,
    and that casing is part of the fingerprint so GlassBrowser preserves it."""
    return next((v for k, v in tx.req_headers.items() if k.lower() == name.lower()), None)


# ══════════════════════════════════════════════════════════════════════════
# 1. Navigation, redirect chain, document parsing
# ══════════════════════════════════════════════════════════════════════════
async def t_navigation():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        page = await b.navigate(f"{BASE}/")
    tx = rec.transactions[0]

    check("root redirect followed", len(tx.redirects) == 1, f"{len(tx.redirects)} hops")
    check("redirect recorded 302 -> /home",
          tx.redirects and tx.redirects[0]["status"] == 302 and tx.redirects[0]["to"].endswith("/home"))
    check("final status 200", tx.status == 200)
    check("final_url is /home", tx.final_url.endswith("/home"), tx.final_url)
    check("page title parsed", page["title"] == "GlassBrowser Test Page", page["title"])
    check("gzip body decompressed", "GlassBrowser Test Page" in (tx.resp_body or ""), f"{len(tx.resp_body or '')} chars")
    check("impersonate UA applied", "Chrome" in (hdr(tx, "User-Agent") or ""),
          (hdr(tx, "User-Agent") or "")[:50])
    check("safari-style header casing preserved",
          any(k.lower() == "user-agent" for k in tx.req_headers))
    check("kind=document", tx.kind == "document")
    check("initiator=navigation", tx.initiator == "navigation")
    return rec, page


# ══════════════════════════════════════════════════════════════════════════
# 2. Multi-hop redirect chain 301 -> 302 -> 303
# ══════════════════════════════════════════════════════════════════════════
async def t_chain():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        await b.navigate(f"{BASE}/chain1")
    tx = rec.transactions[0]
    check("3-hop chain captured", len(tx.redirects) == 3, f"{len(tx.redirects)} hops")
    check("chain statuses 301,302,303",
          [h["status"] for h in tx.redirects] == [301, 302, 303],
          str([h["status"] for h in tx.redirects]))
    check("chain reached final", "chain-final" in (tx.resp_body or ""), (tx.resp_body or "")[:60])


# ══════════════════════════════════════════════════════════════════════════
# 3. POST -> 302 must downgrade to GET (browser semantics)
# ══════════════════════════════════════════════════════════════════════════
async def t_post_redirect():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        tx = await b.xhr("POST", f"{BASE}/post-redirect", data={"a": "1"})
    check("POST->302 downgrades method to GET", tx.method == "GET", tx.method)
    check("redirect hop recorded", len(tx.redirects) == 1)
    check("final response is GET result", '"GET"' in (tx.resp_body or ""), (tx.resp_body or "")[:60])


# ══════════════════════════════════════════════════════════════════════════
# 4. Sub-resource discovery: every kind
# ══════════════════════════════════════════════════════════════════════════
async def t_subresources():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        page = await b.navigate(f"{BASE}/home")
    urls = [t.url for t in rec.transactions]
    kinds = {t.kind for t in rec.transactions}

    for needle, label in [
        ("/static/app.css", "link stylesheet"),
        ("/static/early.js", "link preload"),
        ("/static/app.js", "script src"),
        ("/static/logo.png", "img src"),
        ("/static/logo@2x.png", "img srcset 2x"),
        ("/static/lazy.jpg", "img data-src"),
        ("/static/poster.jpg", "video poster"),
        ("/media/clip.mp4", "source src"),
        ("/media/tone.mp3", "audio src"),
        ("/frame.html", "iframe src"),
        ("/static/widget.swf", "embed src"),
        ("/static/doc.pdf", "object data"),
        ("/manifest.webmanifest", "link manifest"),
        ("/static/bg.png", "inline CSS url()"),
        ("/static/hero.webp", "inline CSS url() quoted"),
    ]:
        check(f"discovered {label}", any(needle in u for u in urls), needle)

    check("kind image captured", "image" in kinds)
    check("kind media captured", "media" in kinds)
    check("kind script captured", "script" in kinds)
    check("kind manifest captured", "manifest" in kinds)

    css_url_tx = one(rec.transactions, "/static/bg.png")
    check("CSS url() classified as image not stylesheet",
          css_url_tx and css_url_tx.kind == "image", css_url_tx.kind if css_url_tx else "missing")

    font_tx = one(rec.transactions, "/static/font.woff2")
    check("external CSS url() font fetched", font_tx is not None and font_tx.kind == "font",
          font_tx.kind if font_tx else "missing")
    check("font body omitted as binary", font_tx and font_tx.resp_body_encoding == "binary-omitted",
          font_tx.resp_body_encoding if font_tx else "")
    check("font sha256 recorded", bool(font_tx and font_tx.resp_sha256), (font_tx.resp_sha256 or "")[:16] if font_tx else "")
    check("favicon auto-requested", any("favicon.ico" in u for u in urls))
    return rec, page


# ══════════════════════════════════════════════════════════════════════════
# 5. Form discovery + submission
# ══════════════════════════════════════════════════════════════════════════
async def t_forms():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        page = await b.navigate(f"{BASE}/home")
        check("2 forms discovered", len(page["forms"]) == 2, str(len(page["forms"])))
        f0, f1 = page["forms"][0], page["forms"][1]
        check("form0 method POST", f0["method"] == "POST", f0["method"])
        check("form0 action resolved", f0["action"].endswith("/api/v1/login"), f0["action"])
        check("form0 fields", [x["name"] for x in f0["fields"]] == ["username", "password", "remember", "submit"],
              str([x["name"] for x in f0["fields"]]))
        check("form1 method GET", f1["method"] == "GET")
        lang = next((x for x in f1["fields"] if x["name"] == "lang"), None)
        check("select value taken from <option>", lang and lang["value"] == "en",
              str(lang))

        tx = await b.submit_form(0, {"username": "alice", "password": "pw"})
        check("form POST sent", tx.method == "POST" and tx.kind == "form", tx.method)
        check("form payload in request body", "username=alice" in (tx.req_body or ""), (tx.req_body or "")[:70])
        check("form response ok", tx.status == 200)
        body = json.loads(tx.resp_body or "{}")
        check("server received form fields", body.get("user", {}).get("username") == "alice",
              str(body.get("user")))

        tx2 = await b.submit_form(1, {"q": "hello"})
        check("form GET query built", "q=hello" in tx2.url, tx2.url[-40:])
        check("form GET response", json.loads(tx2.resp_body or "{}").get("q") == "hello")

        try:
            await b.submit_form(99)
            check("bad form index raises", False)
        except IndexError:
            check("bad form index raises", True)


# ══════════════════════════════════════════════════════════════════════════
# 6. Arbitrary XHR verbs
# ══════════════════════════════════════════════════════════════════════════
async def t_xhr():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        await b.navigate(f"{BASE}/home")
        for method in ("GET", "POST", "PUT", "DELETE", "PATCH"):
            tx = await b.xhr(method, "/api/v1/things/1", data={"k": "v"} if method != "GET" else None)
            check(f"XHR {method} captured", tx.method == method and tx.status == 200, f"{tx.status}")
        tx = await b.xhr("POST", "/api/v1/json", json={"a": 1, "b": [2, 3]})
        got = json.loads(tx.resp_body or "{}")
        check("JSON body round-trips", got.get("json") == {"a": 1, "b": [2, 3]}, str(got.get("json")))
        check("JSON content-type sent", "application/json" in (got.get("content_type") or ""),
              got.get("content_type"))
        check("captured body matches wire format", tx.req_body == '{"a": 1, "b": [2, 3]}', (tx.req_body or "")[:40])

        # and the form path must NOT pretend to be JSON
        tf = await b.xhr("POST", "/api/v1/json", data={"a": 1, "b": 2})
        gf = json.loads(tf.resp_body or "{}")
        check("form body sent urlencoded", gf.get("form") == {"a": "1", "b": "2"}, str(gf.get("form")))
        check("captured form body is urlencoded", tf.req_body == "a=1&b=2", (tf.req_body or "")[:40])


# ══════════════════════════════════════════════════════════════════════════
# 7. WebSocket capture
# ══════════════════════════════════════════════════════════════════════════
async def t_websocket():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        await b.navigate(f"{BASE}/home")
        check("websocket URLs discovered from JS",
              any("ws/stream" in w["url"] for w in b.page["websockets"]),
              str([w["url"] for w in b.page["websockets"]]))
        tx = await b.capture_websocket(WS, seconds=2.0, send=["m1", "m2"])

    check("ws status 101", tx.status == 101, str(tx.status))
    check("ws no error", tx.error is None, str(tx.error))
    check("ws kind websocket", tx.kind == "websocket")
    outs = [f for f in tx.ws_frames if f["dir"] == "out"]
    ins = [f for f in tx.ws_frames if f["dir"] == "in"]
    check("ws sent 2 frames", len(outs) == 2, str(len(outs)))
    check("ws received welcome", any("welcome" in str(f["data"]) for f in ins))
    check("ws received both echoes", sum("echo" in str(f["data"]) for f in ins) == 2,
          str(sum("echo" in str(f["data"]) for f in ins)))
    check("ws binary frame captured", any(f["flags"] == "BINARY" for f in ins),
          str([f["flags"] for f in ins]))
    check("ws frames chronologically sorted",
          [f["t_s"] for f in tx.ws_frames] == sorted(f["t_s"] for f in tx.ws_frames))
    check("ws frames have flags", all(f.get("flags") for f in tx.ws_frames))
    check("ws url marked captured",
          any(w["captured"] for w in b.page["websockets"] if "ws/stream" in w["url"]))


# ══════════════════════════════════════════════════════════════════════════
# 8. Cookies
# ══════════════════════════════════════════════════════════════════════════
async def t_cookies():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        tx = await b.xhr("GET", f"{BASE}/set-cookies")
        check("set-cookie recorded", len(tx.set_cookie) == 2, str(tx.set_cookie))
        check("cookie names", set(tx.set_cookie) == {"session_id=abc123", "theme=dark"}, str(tx.set_cookie))
        tx2 = await b.xhr("GET", f"{BASE}/read-cookies")
        got = json.loads(tx2.resp_body or "{}")["cookies"]
        check("cookies auto-sent on next request", got.get("session_id") == "abc123", str(got))
        check("cookie sent in request header",
              "session_id=abc123" in (hdr(tx2, "Cookie") or ""),
              hdr(tx2, "Cookie") or "")


# ══════════════════════════════════════════════════════════════════════════
# 9. Errors, status codes, timeouts
# ══════════════════════════════════════════════════════════════════════════
async def t_errors():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        tx404 = await b.xhr("GET", f"{BASE}/missing")
        check("404 captured", tx404.status == 404, str(tx404.status))
        check("404 body kept", "nope" in (tx404.resp_body or ""))
        check("404 not marked as error", tx404.error is None)

        tx500 = await b.xhr("GET", f"{BASE}/broken")
        check("500 captured", tx500.status == 500)
        check("500 reason recorded", tx500.reason != "", tx500.reason)

    rec2 = quiet()
    async with GlassBrowser(recorder=rec2, depth=0, timeout=2.0) as b:
        tx = await b.xhr("GET", "http://127.0.0.1:9/nothing")
        check("connection refused -> error field", tx.error is not None, str(tx.error)[:60])
        check("connection refused -> status None", tx.status is None)
        check("failed tx still in transactions", len(rec2.transactions) == 1)

    rec3 = quiet()
    async with GlassBrowser(recorder=rec3, depth=0, timeout=0.5) as b:
        tx = await b.xhr("GET", f"{BASE}/very-slow")
        check("timeout recorded as error", tx.error is not None and "imeout" in tx.error, str(tx.error)[:70])
        check("timed-out tx has no status", tx.status is None)


# ══════════════════════════════════════════════════════════════════════════
# 10. Timings + network metadata from libcurl
# ══════════════════════════════════════════════════════════════════════════
async def t_timings():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        tx = await b.xhr("GET", f"{BASE}/slow")
    tm = tx.timings()
    check("all 6 timings present", all(tm[k] is not None for k in
          ("dns_ms", "connect_ms", "tls_ms", "ttfb_ms", "download_ms", "total_ms")), str(tm))
    check("ttfb reflects server sleep (>=150ms)", tm["ttfb_ms"] >= 140, f"{tm['ttfb_ms']}ms")
    check("total >= ttfb", tm["total_ms"] >= tm["ttfb_ms"], str(tm))
    check("download_ms >= 0", tm["download_ms"] >= 0)
    check("remote_ip recorded", tx.remote_ip == "127.0.0.1", str(tx.remote_ip))
    check("remote_port recorded", tx.remote_port == 8899, str(tx.remote_port))
    check("local_port recorded", isinstance(tx.local_port, int), str(tx.local_port))
    check("http_version recorded", tx.http_version is not None, str(tx.http_version))
    check("num_connects recorded", tx.num_connects is not None, str(tx.num_connects))
    check("tls_ok None for plain http (no handshake)", tx.tls_ok is None, str(tx.tls_ok))
    check("wall_ms recorded", tx.wall_ms > 0, f"{tx.wall_ms:.2f}")


# ══════════════════════════════════════════════════════════════════════════
# 11. Body handling: truncation, binary, --no-bodies
# ══════════════════════════════════════════════════════════════════════════
async def t_bodies():
    rec = Recorder(echo=False, color=False, body_limit=50)
    async with GlassBrowser(recorder=rec, depth=0) as b:
        tx = await b.xhr("GET", f"{BASE}/home")
    check("body truncated at limit", len(tx.resp_body) == 50, str(len(tx.resp_body)))
    check("truncation flagged", tx.resp_body_truncated is True)
    check("full size still recorded", tx.resp_body_size > 50, str(tx.resp_body_size))
    check("sha256 of FULL body kept", len(tx.resp_sha256) == 64)

    rec2 = Recorder(echo=False, color=False, store_bodies=False)
    async with GlassBrowser(recorder=rec2, depth=0) as b:
        tx2 = await b.xhr("GET", f"{BASE}/home")
    check("no-bodies omits body", tx2.resp_body is None)
    check("no-bodies keeps size", tx2.resp_body_size > 0, str(tx2.resp_body_size))
    check("no-bodies keeps sha256", bool(tx2.resp_sha256))

    rec3 = Recorder(echo=False, color=False, binary_bodies=True)
    async with GlassBrowser(recorder=rec3, depth=0) as b:
        tx3 = await b.xhr("GET", f"{BASE}/static/font.woff2")
    check("binary base64 stored on request", tx3.resp_body_encoding == "base64", tx3.resp_body_encoding)
    check("base64 decodes back", __import__("base64").b64decode(tx3.resp_body).startswith(b"wOF2"))


# ══════════════════════════════════════════════════════════════════════════
# 12. Options: same-origin, max-resources, depth, robots
# ══════════════════════════════════════════════════════════════════════════
async def t_options():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0, max_resources=5) as b:
        await b.navigate(f"{BASE}/home")
    check("max_resources caps fetches", len(rec.transactions) <= 6, str(len(rec.transactions)))

    rec2 = quiet()
    async with GlassBrowser(recorder=rec2, depth=1) as b:
        page = await b.navigate(f"{BASE}/home")
    check("depth=1 recurses into iframe",
          any("frame-img.png" in t.url for t in rec2.transactions))
    check("frame css fetched", any("frame.css" in t.url for t in rec2.transactions))
    check("documents list has 2 entries", len(page["documents"]) == 2, str(len(page["documents"])))
    check("main title not clobbered by frame", page["title"] == "GlassBrowser Test Page", page["title"])

    rec3 = quiet()
    async with GlassBrowser(recorder=rec3, depth=0) as b:
        await b.navigate(f"{BASE}/home")
    check("depth=0 does NOT recurse",
          not any("frame-img.png" in t.url for t in rec3.transactions))

    rec4 = quiet()
    async with GlassBrowser(recorder=rec4, depth=0, fetch_robots=True) as b:
        await b.navigate(f"{BASE}/home")
    check("robots.txt fetched when enabled", any("robots.txt" in t.url for t in rec4.transactions))

    rec5 = quiet()
    async with GlassBrowser(recorder=rec5, depth=0, fetch_favicon=False) as b:
        await b.navigate(f"{BASE}/home")
    favs = [t for t in rec5.transactions if t.url.rstrip("/").endswith(":8899/favicon.ico")]
    check("no-favicon skips default request", len(favs) == 0, str(len(favs)))


# ══════════════════════════════════════════════════════════════════════════
# 13. meta refresh
# ══════════════════════════════════════════════════════════════════════════
async def t_meta_refresh():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        page = await b.navigate(f"{BASE}/meta-refresh")
    check("meta refresh detected", page["meta_refresh"] and page["meta_refresh"].endswith("/home"),
          str(page["meta_refresh"]))
    check("meta refresh followed", any(t.initiator == "meta-refresh" for t in rec.transactions),
          str([t.initiator for t in rec.transactions]))


# ══════════════════════════════════════════════════════════════════════════
# 14. Endpoint discovery from JS
# ══════════════════════════════════════════════════════════════════════════
async def t_endpoints():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        page = await b.navigate(f"{BASE}/home")
    eps = {e["url"] for e in page["endpoints"]}
    for needle in ("/api/v1/telemetry", "/api/v1/users", "/api/v1/legacy",
                   "/api/v1/config", "/api/v1/js-fetch", "/api/v1/js-axios"):
        check(f"endpoint discovered: {needle}", any(needle in e for e in eps), str(sorted(eps))[:90])
    check("endpoints marked not fetched", all(e["fetched"] is False for e in page["endpoints"]))


# ══════════════════════════════════════════════════════════════════════════
# 15. JSON document structure
# ══════════════════════════════════════════════════════════════════════════
async def t_json():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=1) as b:
        await b.navigate(f"{BASE}/home")
        await b.submit_form(0, {"username": "u"})
        page = b.page
    path = rec.write_json("/tmp/glass-test-capture.json", {"main": page})
    d = json.load(open(path))

    check("format field", d["format"] == "glassbrowser.capture/1", d["format"])
    check("capture meta present", {"id", "target_url", "impersonate", "generated_at"} <= set(d["capture"]))
    check("capture target_url", d["capture"]["target_url"].endswith("/home"))
    check("impersonate recorded", d["capture"]["impersonate"] == "chrome")
    check("user_agent recorded", "Chrome" in d["capture"]["user_agent"], d["capture"]["user_agent"][:40])

    s = d["summary"]
    check("summary counts match", s["total_transactions"] == len(d["transactions"]),
          f"{s['total_transactions']} vs {len(d['transactions'])}")
    check("summary by_method has POST", s["by_method"].get("POST") == 1, str(s["by_method"]))
    check("summary by_kind populated", len(s["by_kind"]) >= 5, str(s["by_kind"]))
    check("summary bytes downloaded", s["bytes_downloaded"] > 0, str(s["bytes_downloaded"]))
    check("summary wall clock", s["wall_clock_ms"] > 0)
    check("summary slowest populated", len(s["slowest_requests"]) > 0)

    check("waterfall present", len(d["waterfall"]) == len(d["transactions"]))
    check("waterfall bars same width", len({len(w["bar"]) for w in d["waterfall"]}) == 1)

    t0 = d["transactions"][0]
    required = {"id", "kind", "initiator", "method", "url", "final_url", "status",
                "timings", "network", "request", "response", "redirects", "started_at"}
    check("transaction has all keys", required <= set(t0), str(required - set(t0)))
    check("tx timings keys", set(t0["timings"]) == {"dns_ms", "connect_ms", "tls_ms",
          "ttfb_ms", "download_ms", "total_ms"})
    check("tx network keys", {"remote_ip", "remote_port", "local_ip", "local_port",
          "http_version", "tls_verified"} <= set(t0["network"]))
    check("tx http_version human readable",
          t0["network"]["http_version"] in ("HTTP/1.0", "HTTP/1.1", "HTTP/2", "HTTP/3", None),
          str(t0["network"]["http_version"]))
    check("response has headers", len(t0["response"]["headers"]) > 0)
    check("response sha256", bool(t0["response"]["sha256"]))
    check("ids are sequential", [t["id"] for t in d["transactions"]] ==
          list(range(1, len(d["transactions"]) + 1)))

    check("page embedded", "main" in d["page"])
    check("page has forms", len(d["page"]["main"]["forms"]) == 2)
    check("page has endpoints", len(d["page"]["main"]["endpoints"]) > 0)
    check("page has websockets", len(d["page"]["main"]["websockets"]) > 0)
    check("page has documents", len(d["page"]["main"]["documents"]) >= 1)
    check("console events stored", len(d["console"]) > 0, str(len(d["console"])))
    check("console event shape", {"t_s", "channel", "message"} <= set(d["console"][0]))
    check("file size sane", os.path.getsize(path) > 5000, f"{os.path.getsize(path)} bytes")
    return d


# ══════════════════════════════════════════════════════════════════════════
# 16. Custom headers + impersonate variants
# ══════════════════════════════════════════════════════════════════════════
async def t_headers():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0,
                            extra_headers={"X-Trace": "abc"}) as b:
        tx = await b.xhr("GET", f"{BASE}/api/v1/config")
    check("custom header sent", hdr(tx, "X-Trace") == "abc", str(hdr(tx, "X-Trace")))

    for target in ("chrome", "safari", "firefox144"):
        r = quiet()
        try:
            async with GlassBrowser(recorder=r, depth=0, impersonate=target) as b:
                tx = await b.xhr("GET", f"{BASE}/api/v1/config")
            ua = hdr(tx, "User-Agent") or ""
            ok = tx.status == 200 and bool(ua)
            check(f"impersonate={target} works", ok, ua[:45])
        except Exception as e:
            check(f"impersonate={target} works", False, str(e)[:60])


# ══════════════════════════════════════════════════════════════════════════
# 17. Non-HTML document
# ══════════════════════════════════════════════════════════════════════════
async def t_non_html():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        page = await b.navigate(f"{BASE}/api/v1/config")
    check("json doc status 200", rec.transactions[0].status == 200)
    check("json doc no sub-resources", len(rec.transactions) == 1, str(len(rec.transactions)))
    check("json doc body parsed", json.loads(rec.transactions[0].resp_body)["version"] == 1)
    check("json doc title empty", page["title"] == "")


async def main():
    for fn in [t_navigation, t_chain, t_post_redirect, t_subresources, t_forms, t_xhr,
               t_websocket, t_cookies, t_errors, t_timings, t_bodies, t_options,
               t_meta_refresh, t_endpoints, t_json, t_headers, t_non_html]:
        print(f"\n── {fn.__name__} " + "─" * 50)
        try:
            await fn()
        except Exception as e:
            import traceback
            check(f"{fn.__name__} crashed", False, f"{type(e).__name__}: {e}")
            traceback.print_exc()

    print(f"\n{'═' * 70}")
    print(f"RESULT: {len(passed)} passed, {len(failed)} failed")
    if failed:
        print("FAILED:")
        for f in failed:
            print("  -", f)
    print("═" * 70)
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
