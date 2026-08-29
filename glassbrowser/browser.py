"""
browser.py — GlassBrowser: a headless browser engine built entirely on curl_cffi.

No Selenium, no Playwright, no WebDriver, no CDP. Just curl_cffi's impersonated
TLS/HTTP2 stack plus a resource parser and a capture recorder.

It behaves like a browser:
  * follows the full redirect chain (manually, so every hop is captured)
  * parses the HTML document and fetches every sub-resource it references
  * maintains a real cookie jar across the session
  * discovers forms, XHR endpoints and WebSocket URLs
  * can submit forms, fire arbitrary requests and sit on a WebSocket

Everything that crosses the wire is handed to recorder.Recorder.
"""

from __future__ import annotations

import asyncio
import re
import time
from html.parser import HTMLParser
from typing import Any, Optional
from urllib.parse import urljoin, urlparse, urlsplit

from curl_cffi import AsyncSession, Response
from curl_cffi.const import CurlInfo, CurlOpt, CurlWsFlag
from curl_cffi.requests.websockets import WebSocketError, WebSocketTimeout

from .recorder import Recorder, is_textual


# ─────────────────────────────────────────────────────────────────────────────
# constants
# ─────────────────────────────────────────────────────────────────────────────

REDIRECT_STATUSES = (301, 302, 303, 307, 308)

# libcurl infos we pull on every request (session-level in curl_cffi)
CURL_INFOS = [
    CurlInfo.NAMELOOKUP_TIME,
    CurlInfo.CONNECT_TIME,
    CurlInfo.APPCONNECT_TIME,
    CurlInfo.PRETRANSFER_TIME,
    CurlInfo.STARTTRANSFER_TIME,
    CurlInfo.TOTAL_TIME,
    CurlInfo.REDIRECT_TIME,
    CurlInfo.NUM_CONNECTS,
    CurlInfo.SSL_VERIFYRESULT,
    CurlInfo.SPEED_DOWNLOAD_T,
    CurlInfo.PRIMARY_IP,
    CurlInfo.PRIMARY_PORT,
    CurlInfo.LOCAL_IP,
    CurlInfo.LOCAL_PORT,
    CurlInfo.EFFECTIVE_URL,
]

_EXT_KIND = {
    "css": "stylesheet",
    "js": "script", "mjs": "script",
    "png": "image", "jpg": "image", "jpeg": "image", "gif": "image",
    "webp": "image", "svg": "image", "ico": "image", "avif": "image", "bmp": "image",
    "woff": "font", "woff2": "font", "ttf": "font", "otf": "font", "eot": "font",
    "mp4": "media", "webm": "media", "ogg": "media", "mp3": "media", "wav": "media",
    "m3u8": "media", "ts": "media", "m4a": "media", "flac": "media",
    "json": "xhr", "xml": "xhr", "txt": "xhr",
    "html": "document", "htm": "document", "xhtml": "document",
    "wasm": "other", "pdf": "other", "map": "other",
}

_REL_KIND = {
    "stylesheet": "stylesheet",
    "icon": "image", "shortcut icon": "image", "apple-touch-icon": "image",
    "manifest": "manifest", "preload": "prefetch", "prefetch": "prefetch",
    "modulepreload": "script",
}

_RE_CSS_URL = re.compile(r"""url\(\s*['"]?([^'")]+)['"]?\s*\)""", re.I)
_RE_WS_URL = re.compile(r"""(wss?://[^\s'"`)<>]{4,300})""")
_RE_JS_ENDPOINT = re.compile(
    r"""(?:fetch|axios\s*\.\s*(?:get|post|put|delete|patch|head|request))\s*\(?\s*['"]([^'"\s]{1,200})['"]""",
    re.I,
)
# xhr.open("GET", "/path") — the URL is the SECOND argument
_RE_XHR_OPEN = re.compile(
    r"""\.open\s*\(\s*['"][A-Za-z]{3,7}['"]\s*,\s*['"]([^'"\s]{1,300})['"]""", re.I
)
_RE_API_PATH = re.compile(r"""['"](/(?:api|v\d+|graphql|rest|ajax|json|rpc)/[^'"\s]{0,200})['"]""")
_RE_META_REFRESH = re.compile(r"""^\s*\d+\s*;\s*url\s*=\s*(.+?)\s*$""", re.I)

_HTTP_METHODS = {"get", "post", "put", "delete", "patch", "head", "options", "trace"}

_SKIP_SCHEMES = ("javascript:", "data:", "blob:", "mailto:", "tel:", "about:", "#")


def _ext(url: str) -> str:
    path = urlsplit(url).path
    if "." not in path.rsplit("/", 1)[-1]:
        return ""
    return path.rsplit(".", 1)[-1].lower()[:8]


def _norm(url: str) -> str:
    """Strip fragment; keep query."""
    return url.split("#", 1)[0]


def _skippable(url: str) -> bool:
    u = url.strip().lower()
    return not u or u.startswith(_SKIP_SCHEMES)


def _origin(url: str) -> str:
    p = urlparse(url)
    if not p.scheme or not p.netloc:
        return ""
    return f"{p.scheme}://{p.netloc}"


# ─────────────────────────────────────────────────────────────────────────────
# document parser
# ─────────────────────────────────────────────────────────────────────────────

class DocumentParser(HTMLParser):
    """Pulls every fetchable reference out of an HTML document."""

    def __init__(self, base_url: str) -> None:
        super().__init__(convert_charrefs=True)
        self.base = base_url
        self.resources: list[dict] = []      # {url, kind, tag, initiator}
        self.links: list[dict] = []          # <a href>
        self.forms: list[dict] = []
        self.websockets: set[str] = set()
        self.title = ""
        self.meta_refresh: Optional[str] = None
        self.charset: Optional[str] = None
        self.inline_css: list[str] = []
        self.scripts_inline: list[str] = []
        self.scripts_src: list[str] = []

        self._form: Optional[dict] = None
        self._select: Optional[dict] = None
        self._in_title = False
        self._in_script = False
        self._script_buf: list[str] = []
        self._script_src: Optional[str] = None
        self._in_style = False
        self._style_buf: list[str] = []

    def _add(self, url: Optional[str], kind: str, tag: str, initiator: str = "parser") -> None:
        if not url:
            return
        url = url.strip()
        if _skippable(url):
            return
        absu = _norm(urljoin(self.base, url))
        if not absu.startswith(("http://", "https://")):
            return
        self.resources.append({"url": absu, "kind": kind, "tag": tag, "initiator": initiator})

    def handle_starttag(self, tag: str, attrs) -> None:
        a = {k.lower(): (v or "") for k, v in attrs}

        if tag == "link":
            rel = a.get("rel", "").lower()
            kind = _REL_KIND.get(rel, "prefetch")
            self._add(a.get("href"), kind, f"link[rel={rel}]" if rel else "link")
        elif tag == "script":
            src = a.get("src")
            if src:
                self._add(src, "script", "script[src]")
                self.scripts_src.append(_norm(urljoin(self.base, src)))
            else:
                self._in_script = True
                self._script_buf = []
        elif tag == "img":
            self._add(a.get("src"), "image", "img")
            for cand in self._parse_srcset(a.get("srcset", "")):
                self._add(cand, "image", "img[srcset]")
            if a.get("data-src"):
                self._add(a.get("data-src"), "image", "img[data-src]")
        elif tag in ("iframe", "frame"):
            self._add(a.get("src"), "document", tag)
        elif tag in ("source",):
            self._add(a.get("src"), "media", "source")
            for cand in self._parse_srcset(a.get("srcset", "")):
                self._add(cand, "media", "source[srcset]")
        elif tag in ("video", "audio"):
            self._add(a.get("src"), "media", tag)
            self._add(a.get("poster"), "image", f"{tag}[poster]")
        elif tag == "embed":
            self._add(a.get("src"), "other", "embed")
        elif tag == "object":
            self._add(a.get("data"), "other", "object")
        elif tag == "track":
            self._add(a.get("src"), "other", "track")
        elif tag == "a":
            href = a.get("href", "").strip()
            if href and not _skippable(href):
                absu = _norm(urljoin(self.base, href))
                self.links.append({"href": absu, "text": "", "rel": a.get("rel", "")})
                self.websockets.update(_RE_WS_URL.findall(absu))
        elif tag == "form":
            action = a.get("action", "").strip()
            self._form = {
                "index": len(self.forms),
                "action": _norm(urljoin(self.base, action)) if action else self.base,
                "method": (a.get("method") or "GET").upper(),
                "enctype": a.get("enctype", "application/x-www-form-urlencoded"),
                "id": a.get("id", ""),
                "name": a.get("name", ""),
                "fields": [],
            }
        elif tag == "select" and self._form is not None:
            name = a.get("name")
            if name:
                field = {
                    "name": name,
                    "type": "select",
                    "value": "",
                    "options": [],
                }
                self._form["fields"].append(field)
                self._select = field
        elif tag == "option" and getattr(self, "_select", None) is not None:
            val = a.get("value", "")
            self._select["options"].append(val)
            # first option wins unless another is explicitly selected
            if a.get("selected") is not None or not self._select["value"]:
                self._select["value"] = val
        elif tag in ("input", "textarea", "button") and self._form is not None:
            name = a.get("name")
            if name:
                self._form["fields"].append({
                    "name": name,
                    "type": a.get("type", "text" if tag == "input" else tag),
                    "value": a.get("value", ""),
                })
        elif tag == "meta":
            he = a.get("http-equiv", "").lower()
            content = a.get("content", "")
            if he == "refresh" and content:
                m = _RE_META_REFRESH.match(content)
                if m:
                    self.meta_refresh = _norm(urljoin(self.base, m.group(1)))
                    self._add(self.meta_refresh, "document", "meta[refresh]", "meta-refresh")
            if he == "content-type" and "charset=" in content.lower():
                self.charset = content.lower().split("charset=")[-1].strip()
        elif tag == "title":
            self._in_title = True
        elif tag == "style":
            self._in_style = True
            self._style_buf = []

    def handle_endtag(self, tag: str) -> None:
        if tag == "title":
            self._in_title = False
        elif tag == "select":
            self._select = None
        elif tag == "form" and self._form is not None:
            self.forms.append(self._form)
            self._form = None
        elif tag == "script" and self._in_script:
            self._in_script = False
            self.scripts_inline.append("".join(self._script_buf))
        elif tag == "style" and self._in_style:
            self._in_style = False
            self.inline_css.append("".join(self._style_buf))

    def handle_data(self, data: str) -> None:
        if self._in_title:
            self.title += data
        elif self._in_script:
            self._script_buf.append(data)
        elif self._in_style:
            self._style_buf.append(data)

    @staticmethod
    def _parse_srcset(srcset: str) -> list[str]:
        out = []
        for part in (srcset or "").split(","):
            part = part.strip()
            if part:
                out.append(part.split()[0])
        return out

    # ── post-processing ────────────────────────────────────────────────────

    def finalize(self) -> None:
        """Scan inline CSS + inline/external JS text for extra references."""
        for css in self.inline_css:
            for u in _RE_CSS_URL.findall(css):
                kind = _EXT_KIND.get(_ext(u), "stylesheet")
                self._add(u, kind, "style url()")
        for js in self.scripts_inline:
            self.websockets.update(_RE_WS_URL.findall(js))

    def dedup(self) -> list[dict]:
        seen: set[str] = set()
        out: list[dict] = []
        for r in self.resources:
            if r["url"] in seen:
                continue
            seen.add(r["url"])
            out.append(r)
        return out


def scan_text_for_endpoints(text: str, base: str) -> tuple[list[str], list[str]]:
    """Return (endpoints, websocket_urls) found in JS/CSS/HTML text."""
    raw: list[str] = []
    raw += _RE_JS_ENDPOINT.findall(text or "")
    raw += _RE_XHR_OPEN.findall(text or "")
    raw += _RE_API_PATH.findall(text or "")

    eps: list[str] = []
    for m in raw:
        m = m.strip()
        # guard against capturing a verb instead of a URL
        if not m or _skippable(m) or m.lower() in _HTTP_METHODS:
            continue
        eps.append(_norm(urljoin(base, m)))

    ws = _RE_WS_URL.findall(text or "")
    seen: set[str] = set()
    return [e for e in eps if not (e in seen or seen.add(e))], list(dict.fromkeys(ws))


# ─────────────────────────────────────────────────────────────────────────────
# the engine
# ─────────────────────────────────────────────────────────────────────────────

class GlassBrowser:
    """A headless, fully-instrumented browser."""

    def __init__(
        self,
        impersonate: str = "chrome",
        timeout: float = 30.0,
        verify: bool = True,
        max_redirects: int = 15,
        max_resources: int = 150,
        concurrency: int = 12,
        depth: int = 1,
        same_origin: bool = False,
        fetch_favicon: bool = True,
        fetch_robots: bool = False,
        proxy: Optional[str] = None,
        recorder: Optional[Recorder] = None,
        extra_headers: Optional[dict] = None,
    ) -> None:
        self.impersonate = impersonate
        self.timeout = timeout
        self.verify = verify
        self.max_redirects = max_redirects
        self.max_resources = max_resources
        self.concurrency = concurrency
        self.depth = depth
        self.same_origin = same_origin
        self.fetch_favicon = fetch_favicon
        self.fetch_robots = fetch_robots
        self.extra_headers = extra_headers or {}

        self.rec = recorder or Recorder()
        self.rec.impersonate = impersonate

        proxies = None
        if proxy:
            proxies = {"http": proxy, "https": proxy, "ws": proxy, "wss": proxy}

        self.session = AsyncSession(
            impersonate=impersonate,
            timeout=timeout,
            verify=verify,
            curl_infos=CURL_INFOS,
            proxies=proxies,
            headers=self.extra_headers or None,
        )

        self._seen: set[str] = set()          # URLs already requested
        self._parsed_docs: set[str] = set()   # documents whose HTML we already parsed
        self._default_headers: dict[str, str] = {}
        self._sem = asyncio.Semaphore(concurrency)
        self._resource_count = 0
        self.page: dict = {}

    # ── lifecycle ──────────────────────────────────────────────────────────

    async def __aenter__(self) -> "GlassBrowser":
        return self

    async def __aexit__(self, *exc) -> None:
        await self.close()

    async def close(self) -> None:
        try:
            await self.session.close()
        except Exception:
            pass

    # ── real request headers ───────────────────────────────────────────────

    async def probe_default_headers(self, url: str) -> dict:
        """
        Capture the EXACT header set the impersonation profile sends.

        curl_cffi's ``Response.request.headers`` only echoes what the caller
        passed explicitly — the browser-like defaults injected by the
        fingerprint live inside compiled libcurl and are never surfaced. The
        only way to see them is libcurl's debug callback (CURLINFO_HEADER_OUT),
        which needs VERBOSE + DEBUGFUNCTION set at Session level.

        We do that once, on a throwaway session, and reuse the result.
        """
        captured: list[str] = []

        def dbg(type_: int, data: bytes) -> None:
            if type_ == 2:  # CURLINFO_HEADER_OUT
                try:
                    captured.append(data.decode("utf-8", "replace"))
                except Exception:
                    pass

        try:
            async with AsyncSession(
                impersonate=self.impersonate,
                timeout=self.timeout,
                verify=self.verify,
                curl_options={CurlOpt.VERBOSE: 1, CurlOpt.DEBUGFUNCTION: dbg},
            ) as probe:
                await probe.request("GET", url, allow_redirects=False)
        except Exception:
            pass

        headers: dict[str, str] = {}
        if captured:
            for line in captured[0].splitlines()[1:]:  # skip the request line
                if ":" in line:
                    k, v = line.split(":", 1)
                    headers[k.strip()] = v.strip()
        self._default_headers = headers
        if headers:
            self.rec.log("info", f"profile default headers captured: {len(headers)}")
        return headers

    def cookies_for(self, url: str) -> list[str]:
        """What the session jar would send for this URL (domain+path match)."""
        host = (urlparse(url).hostname or "").lower()
        path = urlparse(url).path or "/"
        out: list[str] = []
        try:
            for ck in self.session.cookies.jar:
                dom = (ck.domain or "").lstrip(".").lower()
                if not dom or not (host == dom or host.endswith("." + dom)):
                    continue
                if not path.startswith(ck.path or "/"):
                    continue
                out.append(f"{ck.name}={ck.value}")
        except Exception:
            pass
        return out

    # ── info helpers ───────────────────────────────────────────────────────

    @staticmethod
    def _info(r: Response, key: CurlInfo, default=None):
        try:
            v = r.infos[key]
        except (KeyError, AttributeError):
            return default
        if isinstance(v, bytes):
            try:
                return v.decode("utf-8", "replace")
            except Exception:
                return default
        return v

    def _absorb(self, tx, r: Response, url: str) -> None:
        """Copy a terminal Response into the transaction record."""
        tx.status = r.status_code
        tx.reason = r.reason or ""
        tx.resp_headers = {k: v for k, v in r.headers.items()}
        tx.content_type = r.headers.get("content-type", "") or ""
        tx.final_url = self._info(r, CurlInfo.EFFECTIVE_URL) or url

        content = r.content or b""
        tx.resp_body_size = len(content)
        body, enc, trunc, digest = self.rec.capture_body(content, tx.content_type)
        tx.resp_body, tx.resp_body_encoding, tx.resp_body_truncated, tx.resp_sha256 = body, enc, trunc, digest

        # cookies the server set on this response
        raw_sc = r.headers.get_list("set-cookie") if hasattr(r.headers, "get_list") else []
        if not raw_sc:
            single = r.headers.get("set-cookie")
            raw_sc = [single] if single else []
        tx.set_cookie = [c.split(";")[0].strip() for c in raw_sc if c]

        # timings (libcurl reports seconds)
        dns = self._info(r, CurlInfo.NAMELOOKUP_TIME, 0.0)
        conn = self._info(r, CurlInfo.CONNECT_TIME, 0.0)
        tls = self._info(r, CurlInfo.APPCONNECT_TIME, 0.0)
        start = self._info(r, CurlInfo.STARTTRANSFER_TIME, 0.0)
        total = self._info(r, CurlInfo.TOTAL_TIME, 0.0)
        tx.t_dns = dns
        tx.t_connect = max(conn - dns, 0.0)
        tx.t_tls = max(tls - conn, 0.0) if tls else 0.0
        tx.t_ttfb = start
        tx.t_download = max(total - start, 0.0)
        tx.t_total = total

        # transport
        tx.remote_ip = self._info(r, CurlInfo.PRIMARY_IP) or getattr(r, "primary_ip", None)
        rp = self._info(r, CurlInfo.PRIMARY_PORT)
        tx.remote_port = int(rp) if rp else getattr(r, "primary_port", None)
        tx.local_ip = self._info(r, CurlInfo.LOCAL_IP) or getattr(r, "local_ip", None)
        lp = self._info(r, CurlInfo.LOCAL_PORT)
        tx.local_port = int(lp) if lp else getattr(r, "local_port", None)
        tx.http_version = r.http_version
        tx.num_connects = self._info(r, CurlInfo.NUM_CONNECTS)
        tx.speed_bps = self._info(r, CurlInfo.SPEED_DOWNLOAD_T)
        # SSL_VERIFYRESULT is 0 both for "verified ok" and "no TLS at all",
        # so only trust it when a TLS handshake actually happened.
        sv = self._info(r, CurlInfo.SSL_VERIFYRESULT)
        tx.tls_ok = (sv == 0) if (sv is not None and tls) else None

    # ── the core request, with manual redirect chasing ─────────────────────

    async def _request(
        self,
        url: str,
        kind: str = "xhr",
        initiator: str = "user",
        method: str = "GET",
        data: Any = None,
        json_body: Any = None,
        headers: Optional[dict] = None,
        referer: Optional[str] = None,
    ):
        tx = self.rec.begin(kind, initiator, method, url)
        tx.started_at = time.time()

        # the real outgoing header set: profile defaults + caller overrides.
        # Header names are compared case-insensitively because HTTP/2 lowercases them.
        sent_headers = dict(self._default_headers)
        sent_headers.update(self.extra_headers)
        sent_headers.update(headers or {})
        lower = {k.lower() for k in sent_headers}
        if referer and "referer" not in lower:
            sent_headers["Referer"] = referer
        jar_cookies = self.cookies_for(url)
        if jar_cookies and "cookie" not in lower:
            sent_headers["Cookie"] = "; ".join(jar_cookies)
        if "content-type" not in lower:
            if json_body is not None:
                sent_headers["Content-Type"] = "application/json"
            elif data is not None:
                sent_headers["Content-Type"] = "application/x-www-form-urlencoded"
        tx.req_headers = sent_headers
        tx.req_cookies = jar_cookies

        if json_body is not None:
            tx.req_body, tx.req_body_size, tx.req_body_truncated = self.rec.capture_request_body(json_body, as_json=True)
        elif data is not None:
            tx.req_body, tx.req_body_size, tx.req_body_truncated = self.rec.capture_request_body(data)

        cur, meth, body, jbody = url, method, data, json_body
        try:
            for attempt in range(self.max_redirects + 1):
                req_headers = dict(headers or {})
                if referer:
                    req_headers.setdefault("Referer", referer)

                r = await self.session.request(
                    meth,
                    cur,
                    headers=req_headers or None,
                    data=body,
                    json=jbody,
                    allow_redirects=False,
                )

                if r.status_code in REDIRECT_STATUSES and attempt < self.max_redirects:
                    loc = r.headers.get("Location")
                    if not loc:
                        self._absorb(tx, r, cur)
                        break
                    nxt = _norm(urljoin(cur, loc))
                    tx.redirects.append({
                        "from": cur,
                        "to": nxt,
                        "status": r.status_code,
                        "reason": r.reason or "",
                        "elapsed_ms": round(r.elapsed.total_seconds() * 1000.0, 3),
                        "location": loc,
                    })
                    self.rec.log("nav", f"{r.status_code} {cur} → {nxt}")
                    # browser semantics: 303 always downgrades to GET;
                    # 301/302 downgrade POST -> GET
                    if r.status_code == 303 or (r.status_code in (301, 302) and meth != "GET"):
                        meth, body, jbody = "GET", None, None
                        tx.method = "GET"
                    cur = nxt
                    continue

                self._absorb(tx, r, cur)
                break
            else:
                tx.error = f"too many redirects (> {self.max_redirects})"
        except Exception as e:
            tx.error = f"{type(e).__name__}: {e}"
            self.rec.log("error", f"{method} {url} — {tx.error}")

        tx.final_url = tx.final_url or cur
        self.rec.commit(tx)
        return tx

    async def _fetch_resource(self, res: dict, referer: str):
        url = res["url"]
        async with self._sem:
            if url in self._seen:
                return None
            self._seen.add(url)
            if self._resource_count >= self.max_resources:
                return None
            self._resource_count += 1
            if self.same_origin and _origin(url) != _origin(self.rec.target_url):
                return None
            kind = res.get("kind") or _EXT_KIND.get(_ext(url), "other")
            return await self._request(url, kind=kind, initiator="parser", referer=referer)

    # ── navigation ─────────────────────────────────────────────────────────

    async def navigate(self, url: str) -> dict:
        self.rec.target_url = url
        self.rec.header(f"NAVIGATE  {url}")
        self.rec.log("nav", f"impersonating '{self.impersonate}' — starting navigation")

        if not self._default_headers:
            await self.probe_default_headers(url)

        doc = await self._request(url, kind="document", initiator="navigation", method="GET")

        ua = next((v for k, v in doc.req_headers.items() if k.lower() == "user-agent"), "")
        self.rec.user_agent = ua
        self.page = {
            "url": url,
            "final_url": doc.final_url,
            "status": doc.status,
            "content_type": doc.content_type,
            "title": "",
            "documents": [],
            "forms": [],
            "links": [],
            "endpoints": [],
            "websockets": [],
            "resources": [],
            "meta_refresh": None,
            "cookies": [],
        }
        if doc.error or doc.status is None:
            self.rec.log("error", "navigation failed — nothing to parse")
            return self.page

        ct = (doc.content_type or "").lower()
        looks_html = "html" in ct
        if not ct:  # no content-type: sniff the body like a browser would
            head = (doc.resp_body or "").lstrip()[:200].lower()
            looks_html = head.startswith(("<!doctype html", "<html"))
        if not looks_html:
            self.rec.log("info", f"document is {ct or 'unknown'} — not HTML, skipping discovery")
            self._snapshot_cookies()
            return self.page

        html = doc.resp_body or ""
        if not html:
            self.rec.log("warn", "empty document body — nothing to parse")
            return self.page

        await self._process_document(html, doc.final_url or url, depth=0)
        self._snapshot_cookies()
        return self.page

    async def _process_document(self, html: str, base: str, depth: int) -> None:
        self._parsed_docs.add(base)
        parser = DocumentParser(base)
        try:
            parser.feed(html)
            parser.close()
        except Exception as e:
            self.rec.log("warn", f"HTML parse issue: {type(e).__name__}: {e}")
        parser.finalize()

        title = parser.title.strip()[:300]
        # the top-level document owns the page title; frames only fill it if empty
        if not self.page.get("title"):
            self.page["title"] = title
        if parser.meta_refresh and not self.page.get("meta_refresh"):
            self.page["meta_refresh"] = parser.meta_refresh
        # everything else ACCUMULATES across documents (main page + frames)
        self.page.setdefault("links", []).extend(parser.links[:500])
        if parser.forms:
            base_idx = len(self.page.setdefault("forms", []))
            for f in parser.forms:
                f = dict(f)
                f["index"] = base_idx + f["index"]
                f["document"] = base
                self.page["forms"].append(f)

        # endpoints from inline JS + external JS bodies are merged below
        endpoints, ws_from_inline = scan_text_for_endpoints(
            "\n".join(parser.scripts_inline) + "\n" + "\n".join(parser.inline_css), base
        )
        ws_urls = set(parser.websockets) | set(ws_from_inline)

        self.rec.log(
            "dom",
            f"title={parser.title.strip()[:60]!r} resources={len(parser.dedup())} "
            f"forms={len(parser.forms)} links={len(parser.links)} ws={len(ws_urls)}",
        )
        for f in parser.forms:
            self.rec.log(
                "form",
                f"#{f['index']} {f['method']} {f['action']} fields={[x['name'] for x in f['fields']]}",
            )

        resources = parser.dedup()
        self.page.setdefault("resources", []).extend(
            [{"url": r["url"], "kind": r["kind"], "tag": r["tag"], "document": base} for r in resources]
        )

        # favicon: browsers always ask, even when it is not referenced
        has_icon = any("icon" in r["tag"] for r in resources)
        org = _origin(base)
        if self.fetch_favicon and org and not has_icon:
            resources.append({
                "url": f"{org}/favicon.ico", "kind": "favicon",
                "tag": "default-favicon", "initiator": "parser",
            })

        if self.fetch_robots:
            org = _origin(base)
            if org:
                resources.append({"url": f"{org}/robots.txt", "kind": "robots", "tag": "robots", "initiator": "parser"})

        # ── fetch sub-resources concurrently ───────────────────────────────
        if resources:
            self.rec.header(f"SUB-RESOURCES  ({len(resources)} discovered)")
            self.rec._print(
                self.rec.c.dim("    id  method  status  kind         size      time    url")
            )
            results = await asyncio.gather(
                *[self._fetch_resource(r, base) for r in resources], return_exceptions=True
            )
            for r_ in results:
                if isinstance(r_, Exception):
                    self.rec.log("error", f"resource task failed: {r_}")

            # Mine fetched bodies for further references. A real browser also
            # fetches the url() assets declared inside an EXTERNAL stylesheet
            # (fonts, background images), so we do a second pass for those.
            css_assets: list[dict] = []
            for tx in self.rec.transactions:
                if not tx.resp_body or not tx.final_url:
                    continue
                is_css = tx.kind == "stylesheet" or "css" in (tx.content_type or "").lower()
                if tx.kind == "script" or is_css:
                    eps, wss = scan_text_for_endpoints(tx.resp_body, tx.final_url)
                    endpoints.extend(eps)
                    ws_urls.update(wss)
                if is_css:
                    for u in _RE_CSS_URL.findall(tx.resp_body):
                        u = u.strip()
                        if _skippable(u):
                            continue
                        absu = _norm(urljoin(tx.final_url, u))
                        css_assets.append({
                            "url": absu,
                            "kind": _EXT_KIND.get(_ext(absu), "other"),
                            "tag": "css url()",
                            "initiator": "parser",
                        })

            if css_assets:
                known = {r["url"] for r in resources}
                fresh = [a for a in css_assets if a["url"] not in known]
                if fresh:
                    self.rec.log("dom", f"{len(fresh)} asset(s) referenced by external CSS")
                    await asyncio.gather(
                        *[self._fetch_resource(a, base) for a in fresh],
                        return_exceptions=True,
                    )

        # iframe / nested document recursion.
        # The frame body was usually already downloaded as a sub-resource, so
        # reuse that transaction instead of fetching twice.
        if depth < self.depth:
            doc_urls = [r["url"] for r in resources if r["kind"] == "document"]
            for du in doc_urls:
                if du in self._parsed_docs:
                    continue
                self._parsed_docs.add(du)
                tx = next(
                    (t for t in reversed(self.rec.transactions) if t.url == du and t.resp_body),
                    None,
                )
                if tx is None:
                    tx = await self._request(du, kind="document", initiator="parser", referer=base)
                if tx and not tx.error and tx.resp_body and "html" in (tx.content_type or "").lower():
                    self.rec.log("nav", f"entering frame {tx.final_url or du}")
                    await self._process_document(tx.resp_body, tx.final_url or du, depth + 1)

        endpoints = list(dict.fromkeys(endpoints))
        ws_urls = list(dict.fromkeys(ws_urls))
        ep_list = self.page.setdefault("endpoints", [])
        have_ep = {e["url"] for e in ep_list}
        for e in endpoints:
            if e not in have_ep:
                ep_list.append({"url": e, "fetched": False, "document": base})
                have_ep.add(e)
        ws_list = self.page.setdefault("websockets", [])
        have_ws = {w["url"] for w in ws_list}
        for w in ws_urls:
            if w not in have_ws:
                ws_list.append({"url": w, "captured": False, "document": base})
                have_ws.add(w)
        self.page.setdefault("documents", []).append({
            "url": base, "title": title, "depth": depth,
            "forms": len(parser.forms), "links": len(parser.links),
            "resources": len(resources), "endpoints": len(endpoints),
            "websockets": len(ws_urls),
        })

        if endpoints:
            self.rec.log("dom", f"discovered {len(endpoints)} XHR/API endpoints (not fetched)")
        if ws_urls:
            self.rec.log("ws", f"discovered {len(ws_urls)} WebSocket URL(s): {ws_urls[:4]}")

        # meta refresh
        if parser.meta_refresh:
            self.rec.log("nav", f"following <meta http-equiv=refresh> → {parser.meta_refresh}")
            mtx = await self._request(parser.meta_refresh, kind="document", initiator="meta-refresh", referer=base)
            if mtx and not mtx.error and mtx.resp_body and "html" in (mtx.content_type or "").lower():
                await self._process_document(mtx.resp_body, mtx.final_url or parser.meta_refresh, depth + 1)

    def _snapshot_cookies(self) -> None:
        try:
            jar = self.session.cookies
            snap = []
            for ck in jar.jar:
                snap.append({
                    "name": ck.name,
                    "value": ck.value,
                    "domain": ck.domain,
                    "path": ck.path,
                    "secure": bool(ck.secure),
                    "expires": ck.expires,
                })
            self.page["cookies"] = snap
            if snap:
                self.rec.log("cookie", f"jar holds {len(snap)} cookie(s): {[c['name'] for c in snap]}")
        except Exception as e:
            self.rec.log("warn", f"cookie snapshot failed: {e}")

    # ── user-driven actions ────────────────────────────────────────────────

    async def submit_form(
        self,
        index: int,
        data: Optional[dict] = None,
        overrides: Optional[dict] = None,
    ):
        """Submit a discovered <form> the way a browser would."""
        forms = self.page.get("forms") or []
        if not forms or index >= len(forms):
            raise IndexError(f"no form with index {index} (found {len(forms)})")
        form = forms[index]
        payload = {f["name"]: f["value"] for f in form["fields"]}
        payload.update(data or {})
        method = (overrides or {}).get("method", form["method"]).upper()

        self.rec.header(f"FORM SUBMIT  #{index} {method} {form['action']}")
        self.rec.log("form", f"payload={payload}")

        action = form["action"]
        if method == "GET":
            from urllib.parse import urlencode, urlsplit, urlunsplit
            sp = urlsplit(action)
            # urlunsplit() prepends its own '?', so the query must NOT contain one
            sep = "&" if sp.query else ""
            query = f"{sp.query}{sep}{urlencode(payload)}"
            url = urlunsplit((sp.scheme, sp.netloc, sp.path, query, ""))
            return await self._request(url, kind="form", initiator="form", method="GET", referer=self.rec.target_url)

        return await self._request(
            action, kind="form", initiator="form", method=method,
            data=payload, referer=self.rec.target_url,
        )

    def _resolve(self, url: str) -> str:
        """Resolve a possibly-relative URL against the current page."""
        if re.match(r"^https?://", url, re.I):
            return url
        base = self.rec.target_url
        if not base:
            raise ValueError(
                f"cannot resolve relative URL {url!r} — call navigate() first, "
                "or pass an absolute URL"
            )
        return urljoin(base, url)

    async def xhr(
        self,
        method: str,
        url: str,
        data: Any = None,
        json: Any = None,
        headers: Optional[dict] = None,
    ):
        """
        Fire an arbitrary request, like page JS calling fetch().

        ``data`` is sent as application/x-www-form-urlencoded (what curl_cffi
        does with a dict). Pass ``json`` to send a JSON body instead.
        """
        absu = self._resolve(url)
        if not self._default_headers:
            await self.probe_default_headers(absu)
        self.rec.header(f"XHR  {method} {absu}")
        return await self._request(
            absu, kind="xhr", initiator="user", method=method.upper(),
            data=data, json_body=json, headers=headers,
            referer=self.rec.target_url or None,
        )

    async def capture_websocket(
        self,
        url: str,
        seconds: float = 5.0,
        send: Optional[list[str]] = None,
        max_frames: int = 100,
    ):
        """Open a WebSocket and record every frame in both directions."""
        from urllib.parse import urljoin as _uj
        absu = _uj(self.rec.target_url or url, url)
        self.rec.header(f"WEBSOCKET  {absu}")

        tx = self.rec.begin("websocket", "user", "GET", absu)
        tx.started_at = time.time()
        try:
            async with self.session.ws_connect(
                absu, impersonate=self.impersonate, timeout=self.timeout
            ) as ws:
                tx.status = 101
                tx.reason = "Switching Protocols"
                self.rec.log("ws", "connected")

                for msg in send or []:
                    await ws.send_str(msg)
                    tx.ws_frames.append({
                        "dir": "out", "data": msg, "flags": "TEXT",
                        "t_s": round(time.time() - tx.started_at, 3),
                    })

                deadline = time.time() + seconds
                while time.time() < deadline and len(tx.ws_frames) < max_frames:
                    remaining = deadline - time.time()
                    if remaining <= 0:
                        break
                    try:
                        # AsyncWebSocket.recv() has a NATIVE timeout that raises
                        # WebSocketTimeout — using asyncio.wait_for here instead
                        # would surface asyncio.TimeoutError and read as a failure.
                        payload, flags = await ws.recv(timeout=min(1.0, remaining))
                    except WebSocketTimeout:
                        continue
                    except (WebSocketError, asyncio.CancelledError):
                        break

                    names = [n for n in ("TEXT", "BINARY", "CONT", "CLOSE", "PING", "PONG")
                             if flags & getattr(CurlWsFlag, n)]
                    try:
                        shown: Any = payload.decode("utf-8")
                    except Exception:
                        shown = f"<{len(payload)} bytes>"
                    tx.ws_frames.append({
                        "dir": "in",
                        "data": shown,
                        "flags": "|".join(names) or str(flags),
                        "size": len(payload),
                        "t_s": round(time.time() - tx.started_at, 3),
                    })
                self.rec.log("ws", f"captured {len(tx.ws_frames)} frame(s)")
        except Exception as e:
            tx.error = f"{type(e).__name__}: {e}"
            self.rec.log("error", f"websocket failed — {tx.error}")

        # sends are queued before the first read, so sort by real timestamp to
        # show frames in the order they actually crossed the wire
        tx.ws_frames.sort(key=lambda f: f.get("t_s", 0.0))

        for entry in self.page.get("websockets", []):
            if entry["url"] == absu:
                entry["captured"] = True
        self.rec.commit(tx)
        return tx
