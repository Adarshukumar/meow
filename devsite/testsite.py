"""
testsite.py — a deliberately rich local website used to exercise GlassBrowser.

Covers: redirect chains (301/302/303), cookies, sub-resources of every kind
(css/js/img/font/media/iframe), srcset, inline+external CSS url(), JS with
fetch()/axios/XHR endpoints and ws:// URLs, forms (GET+POST), meta refresh,
404/500 errors, slow responses, gzip, a JSON API, and WebSocket endpoints.
"""

import asyncio
import gzip

from aiohttp import web

PNG = bytes.fromhex(
    "89504e470d0a1a0a0000000d494844520000000100000001080600000"
    "01f15c4890000000a49444154789c6300010000050001"
    "0d0a2db40000000049454e44ae426082"
)
WOFF = b"wOF2" + b"\x00" * 60

PAGE = """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <title>GlassBrowser Test Page</title>
  <link rel="stylesheet" href="/static/app.css">
  <link rel="preload" href="/static/early.js" as="script">
  <link rel="icon" href="/static/favicon.ico">
  <link rel="manifest" href="/manifest.webmanifest">
  <style>
    body { background: url('/static/bg.png'); }
    .hero { background-image: url("/static/hero.webp"); }
  </style>
  <script src="/static/app.js" defer></script>
  <script>
    const API = "/api/v1/config";
    fetch("/api/v1/telemetry", {method:"POST"});
    axios.get("/api/v1/users");
    const xhr = new XMLHttpRequest(); xhr.open("GET", "/api/v1/legacy");
    const sock = new WebSocket("ws://127.0.0.1:8899/ws/stream");
  </script>
</head>
<body>
  <img src="/static/logo.png" srcset="/static/logo.png 1x, /static/logo@2x.png 2x" alt="logo">
  <img data-src="/static/lazy.jpg" src="">
  <video poster="/static/poster.jpg"><source src="/media/clip.mp4" type="video/mp4"></video>
  <audio src="/media/tone.mp3"></audio>
  <iframe src="/frame.html"></iframe>
  <embed src="/static/widget.swf">
  <object data="/static/doc.pdf"></object>

  <form id="login" action="/api/v1/login" method="POST" enctype="application/x-www-form-urlencoded">
    <input name="username" type="text" value="">
    <input name="password" type="password" value="">
    <input name="remember" type="checkbox" value="1">
    <button name="submit" value="go">Login</button>
  </form>

  <form id="search" action="/search" method="GET">
    <input name="q" value="glassbrowser">
    <select name="lang"><option value="en">EN</option></select>
  </form>

  <a href="/about">About</a>
  <a href="https://external.example/page">External</a>
  <a href="#anchor">Anchor</a>
  <a href="mailto:x@y.z">Mail</a>
  <a href="javascript:void(0)">JS</a>
</body>
</html>"""

CSS = """
@font-face { font-family: 'G'; src: url('/static/font.woff2') format('woff2'); }
body { margin: 0; background: url("/static/css-bg.png"); }
.a { background-image: url(/static/css-hero.jpg); }
@import url("/static/imported.css");
"""

JS = """
const ENDPOINT = "/api/v1/from-js";
fetch("/api/v1/js-fetch", {method:"POST", body:"{}"});
axios.post("/api/v1/js-axios", {});
const s = new WebSocket("ws://127.0.0.1:8899/ws/fromjs");
async function load() { const r = await fetch("/api/v1/late"); return r.json(); }
"""

FRAME = """<!DOCTYPE html><html><head><title>Frame</title>
<link rel="stylesheet" href="/static/frame.css"></head>
<body><img src="/static/frame-img.png"><p>inside frame</p></body></html>"""


async def root(request):
    raise web.HTTPFound("/home")


async def chain1(request):
    raise web.HTTPMovedPermanently("/chain2")


async def chain2(request):
    raise web.HTTPFound("/chain3")


async def chain3(request):
    raise web.HTTPSeeOther("/chain-final")


async def chain_final(request):
    return web.json_response({"reached": "chain-final", "via": "301->302->303"})


async def post_then_get(request):
    if request.method == "POST":
        raise web.HTTPFound("/home")
    return web.json_response({"method": request.method})


async def home(request):
    body = gzip.compress(PAGE.encode())
    return web.Response(
        body=body,
        headers={"Content-Type": "text/html; charset=utf-8", "Content-Encoding": "gzip"},
    )


async def frame(request):
    return web.Response(text=FRAME, content_type="text/html")


async def meta_refresh(request):
    return web.Response(
        text='<html><head><meta http-equiv="refresh" content="0; url=/home"></head>'
             "<body>redirecting</body></html>",
        content_type="text/html",
    )


async def set_cookies(request):
    r = web.json_response({"ok": True})
    r.set_cookie("session_id", "abc123", path="/")
    r.set_cookie("theme", "dark", path="/")
    return r


async def read_cookies(request):
    return web.json_response({"cookies": dict(request.cookies)})


async def css(request):
    return web.Response(text=CSS, content_type="text/css")


async def js(request):
    return web.Response(text=JS, content_type="application/javascript")


async def binary(request):
    name = request.match_info["name"]
    if name.endswith(".woff2"):
        return web.Response(body=WOFF, content_type="font/woff2")
    if name.endswith((".png", ".jpg", ".webp", ".ico")):
        return web.Response(body=PNG, content_type="image/png")
    return web.Response(body=b"\x00\x01\x02\x03", content_type="application/octet-stream")


async def media(request):
    return web.Response(body=b"\x00" * 2048, content_type="video/mp4")


async def manifest(request):
    return web.json_response({"name": "test", "start_url": "/home"})


async def api_config(request):
    return web.json_response({"feature_flags": {"capture": True}, "version": 1})


async def api_login(request):
    data = await request.post()
    return web.json_response({"logged_in": True, "user": dict(data)})


async def api_echo(request):
    raw = await request.read()
    ct = request.headers.get("Content-Type", "")
    parsed = None
    if raw and ct.startswith("application/json"):
        try:
            parsed = await request.json()
        except Exception:
            parsed = None
    form = dict(await request.post()) if raw else {}
    return web.json_response({
        "method": request.method,
        "content_type": ct,
        "json": parsed,
        "form": form,
        "raw_len": len(raw),
    })


async def search(request):
    return web.json_response({"q": request.query.get("q"), "lang": request.query.get("lang")})


async def slow(request):
    await asyncio.sleep(0.15)
    return web.json_response({"slept": 0.15})


async def very_slow(request):
    await asyncio.sleep(3.0)
    return web.json_response({"slept": 3.0})


async def not_found(request):
    return web.json_response({"error": "nope"}, status=404)


async def server_error(request):
    return web.Response(text="boom", status=500)


async def robots(request):
    return web.Response(text="User-agent: *\nDisallow: /admin\n", content_type="text/plain")


async def ws_stream(request):
    ws = web.WebSocketResponse()
    await ws.prepare(request)
    await ws.send_json({"type": "welcome", "channel": "test"})
    n = 0
    async for msg in ws:
        if msg.type == web.WSMsgType.TEXT:
            await ws.send_json({"type": "echo", "you_said": msg.data, "n": n})
            n += 1
            if n >= 2:
                await ws.send_bytes(b"\x01\x02binary")
        elif msg.type == web.WSMsgType.BINARY:
            await ws.send_bytes(msg.data)
    return ws


async def ws_fromjs(request):
    ws = web.WebSocketResponse()
    await ws.prepare(request)
    await ws.send_str("hello-from-js-ws")
    await ws.close()
    return ws


app = web.Application()
app.router.add_get("/", root)
app.router.add_get("/home", home)
app.router.add_get("/frame.html", frame)
app.router.add_get("/meta-refresh", meta_refresh)
app.router.add_get("/chain1", chain1)
app.router.add_get("/chain2", chain2)
app.router.add_get("/chain3", chain3)
app.router.add_get("/chain-final", chain_final)
app.router.add_route("*", "/post-redirect", post_then_get)
app.router.add_get("/set-cookies", set_cookies)
app.router.add_get("/read-cookies", read_cookies)
app.router.add_get("/static/app.css", css)
app.router.add_get("/static/imported.css", css)
app.router.add_get("/static/frame.css", css)
app.router.add_get("/static/app.js", js)
app.router.add_get("/static/early.js", js)
app.router.add_get("/static/{name}", binary)
app.router.add_get("/media/{name}", media)
app.router.add_get("/manifest.webmanifest", manifest)
app.router.add_get("/api/v1/config", api_config)
app.router.add_route("*", "/api/v1/login", api_login)
app.router.add_route("*", "/api/v1/{tail:.*}", api_echo)
app.router.add_get("/search", search)
app.router.add_get("/slow", slow)
app.router.add_get("/very-slow", very_slow)
app.router.add_get("/missing", not_found)
app.router.add_get("/broken", server_error)
app.router.add_get("/robots.txt", robots)
app.router.add_get("/ws/stream", ws_stream)
app.router.add_get("/ws/fromjs", ws_fromjs)


if __name__ == "__main__":
    web.run_app(app, host="127.0.0.1", port=8899, print=None)
