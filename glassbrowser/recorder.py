"""
recorder.py — capture layer for GlassBrowser.

Owns three things:
  1. the Transaction record (every byte a request/response exchanged)
  2. the live console view (DevTools-style network panel)
  3. the JSON capture document written to disk

Nothing here touches the network. `browser.py` feeds it.
"""

from __future__ import annotations

import hashlib
import json
import os
import sys
import time
import uuid
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Optional


# ─────────────────────────────────────────────────────────────────────────────
# formatting helpers
# ─────────────────────────────────────────────────────────────────────────────

def human_bytes(n: Optional[int]) -> str:
    """1536 -> '1.5 kB'. Returns '-' for None."""
    if n is None:
        return "-"
    n = float(n)
    for unit in ("B", "kB", "MB", "GB"):
        if n < 1024 or unit == "GB":
            return f"{n:.1f} {unit}" if unit != "B" else f"{int(n)} B"
        n /= 1024
    return f"{n:.1f} GB"


def human_ms(sec: Optional[float]) -> str:
    """0.0214 -> '21 ms'."""
    if sec is None:
        return "-"
    ms = sec * 1000.0
    if ms < 1:
        return f"{ms * 1000:.0f} us"
    if ms < 1000:
        return f"{ms:.0f} ms"
    return f"{ms / 1000:.2f} s"


class _C:
    """ANSI colours, disabled when not a TTY or NO_COLOR is set."""

    def __init__(self, enabled: bool) -> None:
        self.on = enabled

    def _w(self, code: str, s: str) -> str:
        return f"\033[{code}m{s}\033[0m" if self.on else s

    def dim(self, s):    return self._w("2", s)
    def bold(self, s):   return self._w("1", s)
    def red(self, s):    return self._w("31", s)
    def green(self, s):  return self._w("32", s)
    def yellow(self, s): return self._w("33", s)
    def blue(self, s):   return self._w("34", s)
    def magenta(self, s): return self._w("35", s)
    def cyan(self, s):   return self._w("36", s)

    def status(self, code: Optional[int]) -> str:
        if code is None:
            return self.red("ERR")
        if code < 300:
            return self.green(str(code))
        if code < 400:
            return self.yellow(str(code))
        return self.red(str(code))


TEXTUAL_HINTS = (
    "text/", "json", "xml", "javascript", "ecmascript", "x-www-form-urlencoded",
    "html", "css", "csv", "svg", "graphql", "manifest", "x-ndjson", "yaml",
)


def is_textual(content_type: str) -> bool:
    ct = (content_type or "").lower()
    return any(h in ct for h in TEXTUAL_HINTS)


# ─────────────────────────────────────────────────────────────────────────────
# the record
# ─────────────────────────────────────────────────────────────────────────────

@dataclass
class Transaction:
    """One complete network exchange, including any redirect hops it caused."""

    id: int
    kind: str                       # document, stylesheet, script, image, font, media, xhr, form, websocket, meta, favicon, robots, unknown
    initiator: str                  # navigation, parser, meta-refresh, user, form, websocket, prefetch
    method: str
    url: str

    # request side
    req_headers: dict = field(default_factory=dict)
    req_body: Optional[str] = None
    req_body_size: int = 0
    req_body_truncated: bool = False
    req_cookies: list = field(default_factory=list)

    # response side
    status: Optional[int] = None
    reason: str = ""
    resp_headers: dict = field(default_factory=dict)
    resp_body: Optional[str] = None
    resp_body_size: int = 0
    resp_body_truncated: bool = False
    resp_body_encoding: str = "utf-8"
    resp_sha256: Optional[str] = None
    content_type: str = ""
    http_version: Optional[int] = None
    set_cookie: list = field(default_factory=list)

    # redirect chain: list of {from, to, status, elapsed_s}
    redirects: list = field(default_factory=list)
    final_url: str = ""

    # timings (seconds, straight from libcurl)
    t_dns: Optional[float] = None
    t_connect: Optional[float] = None
    t_tls: Optional[float] = None
    t_ttfb: Optional[float] = None
    t_download: Optional[float] = None
    t_total: Optional[float] = None

    # network / transport
    remote_ip: Optional[str] = None
    remote_port: Optional[int] = None
    local_ip: Optional[str] = None
    local_port: Optional[int] = None
    tls_ok: Optional[bool] = None
    num_connects: Optional[int] = None
    speed_bps: Optional[int] = None

    # websocket-only
    ws_frames: list = field(default_factory=list)

    error: Optional[str] = None
    started_at: float = field(default_factory=time.time)
    wall_ms: float = 0.0

    # ── serialisation ──────────────────────────────────────────────────────

    def timings(self) -> dict:
        return {
            "dns_ms": _ms(self.t_dns),
            "connect_ms": _ms(self.t_connect),
            "tls_ms": _ms(self.t_tls),
            "ttfb_ms": _ms(self.t_ttfb),
            "download_ms": _ms(self.t_download),
            "total_ms": _ms(self.t_total),
        }

    def to_dict(self) -> dict:
        d = {
            "id": self.id,
            "kind": self.kind,
            "initiator": self.initiator,
            "method": self.method,
            "url": self.url,
            "final_url": self.final_url or self.url,
            "status": self.status,
            "reason": self.reason,
            "error": self.error,
            "timings": self.timings(),
            "network": {
                "remote_ip": self.remote_ip,
                "remote_port": self.remote_port,
                "local_ip": self.local_ip,
                "local_port": self.local_port,
                "http_version": http_version_name(self.http_version),
                "tls_verified": self.tls_ok,
                "tcp_connections": self.num_connects,
                "download_speed_bps": self.speed_bps,
            },
            "request": {
                "method": self.method,
                "headers": self.req_headers,
                "cookies": self.req_cookies,
                "body_size": self.req_body_size,
                "body": self.req_body,
                "body_truncated": self.req_body_truncated,
            },
            "response": None,
            "redirects": self.redirects,
            "started_at": datetime.fromtimestamp(self.started_at, tz=timezone.utc).isoformat(),
            "wall_ms": round(self.wall_ms, 3),
        }
        if self.status is not None or self.resp_headers:
            d["response"] = {
                "status": self.status,
                "reason": self.reason,
                "content_type": self.content_type,
                "headers": self.resp_headers,
                "set_cookie": self.set_cookie,
                "body_size": self.resp_body_size,
                "body_encoding": self.resp_body_encoding,
                "body": self.resp_body,
                "body_truncated": self.resp_body_truncated,
                "sha256": self.resp_sha256,
            }
        if self.ws_frames:
            d["websocket_frames"] = self.ws_frames
        return d


def _ms(sec: Optional[float]) -> Optional[float]:
    return round(sec * 1000.0, 3) if sec is not None else None


def http_version_name(v: Optional[int]) -> Optional[str]:
    """CURLINFO_HTTP_VERSION int -> readable name (1=1.0, 2=1.1, 3=h2, 4=h3)."""
    return {1: "HTTP/1.0", 2: "HTTP/1.1", 3: "HTTP/2", 4: "HTTP/3"}.get(v or 0, None)


# ─────────────────────────────────────────────────────────────────────────────
# the recorder
# ─────────────────────────────────────────────────────────────────────────────

@dataclass
class ConsoleEvent:
    t: float
    channel: str        # nav, net, dom, form, ws, cookie, warn, error, info
    message: str


class Recorder:
    """Collects transactions + log events, renders them live, writes JSON."""

    def __init__(
        self,
        echo: bool = True,
        color: Optional[bool] = None,
        body_limit: int = 256 * 1024,
        store_bodies: bool = True,
        binary_bodies: bool = False,
    ) -> None:
        if color is None:
            color = sys.stdout.isatty() and not os.environ.get("NO_COLOR")
        self.c = _C(bool(color))
        self.echo = echo
        self.body_limit = body_limit
        self.store_bodies = store_bodies
        self.binary_bodies = binary_bodies

        self.transactions: list[Transaction] = []
        self.events: list[ConsoleEvent] = []
        self.t0 = time.time()
        self._seq = 0
        self.target_url = ""
        self.impersonate = ""
        self.user_agent = ""

        self._print(
            self.c.bold(self.c.cyan("GlassBrowser")) + self.c.dim(" — headless capture engine on curl_cffi")
        )
        self._print(self.c.dim("─" * 78))

    # ── lifecycle ──────────────────────────────────────────────────────────

    def begin(self, kind: str, initiator: str, method: str, url: str) -> Transaction:
        self._seq += 1
        tx = Transaction(id=self._seq, kind=kind, initiator=initiator, method=method, url=url)
        self.transactions.append(tx)
        return tx

    def commit(self, tx: Transaction) -> None:
        tx.wall_ms = (time.time() - tx.started_at) * 1000.0
        self._render_tx(tx)

    # ── console ────────────────────────────────────────────────────────────

    def _print(self, line: str = "") -> None:
        if self.echo:
            print(line, flush=True)

    def log(self, channel: str, message: str) -> None:
        self.events.append(ConsoleEvent(time.time() - self.t0, channel, message))
        tag = {
            "nav":    self.c.bold(self.c.blue("NAV ")),
            "net":    self.c.cyan("NET "),
            "dom":    self.c.magenta("DOM "),
            "form":   self.c.yellow("FORM"),
            "ws":     self.c.magenta("WS  "),
            "cookie": self.c.yellow("CKIE"),
            "warn":   self.c.yellow("WARN"),
            "error":  self.c.red("ERR "),
            "info":   self.c.dim("INFO"),
        }.get(channel, self.c.dim(channel.upper().ljust(4)))
        body = message if channel in ("nav", "error") else self.c.dim(message)
        self._print(f"  {self.c.dim(f'{time.time() - self.t0:6.2f}s')}  {tag}  {body}")

    def header(self, text: str) -> None:
        self._print()
        self._print(self.c.bold(text))
        self._print(self.c.dim("─" * 78))

    def _render_tx(self, tx: Transaction) -> None:
        c = self.c
        # pad the RAW value first, then colourise — ANSI escapes would break rjust
        raw_status = str(tx.status) if tx.status is not None else "ERR"
        status = " " * max(0, 6 - len(raw_status)) + c.status(tx.status)
        size = human_bytes(tx.resp_body_size) if tx.status is not None else "-"
        total = human_ms(tx.t_total) if tx.t_total is not None else human_ms(tx.wall_ms / 1000.0)

        url = tx.url
        if len(url) > 52:
            url = url[:49] + "..."

        method = tx.method.ljust(6)
        kind = tx.kind.ljust(11)[:11]
        line = (
            f"  {c.dim(f'{tx.id:4}')}"
            f"  {c.bold(method)}"
            f"  {status}"
            f"  {kind}"
            f"  {size:>9}"
            f"  {total:>8}"
            f"  {url}"
        )
        self._print(line)

        for hop in tx.redirects:
            self._print(
                f"       {c.dim('└─')}"
                f" {c.yellow(str(hop['status']))}"
                f" {c.dim(hop['from'][:44])}"
                f" {c.dim('→')} {c.dim(hop['to'][:44])}"
            )

        for fr in tx.ws_frames:
            arrow = "→" if fr["dir"] == "out" else "←"
            col = c.blue if fr["dir"] == "out" else c.green
            payload = str(fr["data"])
            if len(payload) > 60:
                payload = payload[:57] + "..."
            flag_label = c.dim(str(fr["flags"]).ljust(12))
            self._print(f"       {c.dim('└─')} {col(arrow)} {flag_label} {payload}")

        if tx.error:
            self._print(f"       {c.dim('└─')} {c.red('error')}: {tx.error[:110]}")

        sc = tx.set_cookie
        if sc:
            self._print(f"       {c.dim('└─')} {c.yellow('set-cookie')}: {', '.join(sc)[:110]}")

    # ── body capture helpers ───────────────────────────────────────────────

    def capture_body(self, content: bytes, content_type: str) -> tuple[Optional[str], str, bool, Optional[str]]:
        """-> (stored_body, encoding_label, truncated, sha256)"""
        digest = hashlib.sha256(content).hexdigest() if content else None
        if not self.store_bodies:
            return None, "omitted", False, digest
        if is_textual(content_type):
            try:
                text = content.decode("utf-8", errors="replace")
                enc = "utf-8"
            except Exception:
                return None, "undecodable", False, digest
            if len(text) > self.body_limit:
                return text[: self.body_limit], enc, True, digest
            return text, enc, False, digest
        # binary
        if self.binary_bodies:
            import base64
            b64 = base64.b64encode(content).decode("ascii")
            if len(b64) > self.body_limit:
                return b64[: self.body_limit], "base64(truncated)", True, digest
            return b64, "base64", False, digest
        return None, "binary-omitted", False, digest

    def capture_request_body(self, data: Any, as_json: bool = False) -> tuple[Optional[str], int, bool]:
        """
        Serialise an outgoing body EXACTLY the way curl_cffi will put it on the
        wire — a dict sent as form data becomes a=b&c=d, not JSON.
        """
        if data is None:
            return None, 0, False
        if isinstance(data, (bytes, bytearray)):
            raw = bytes(data)
        elif isinstance(data, str):
            raw = data.encode("utf-8", "replace")
        elif as_json:
            raw = json.dumps(data, ensure_ascii=False).encode("utf-8")
        elif isinstance(data, dict):
            from urllib.parse import urlencode
            raw = urlencode(data).encode("utf-8")
        else:
            try:
                raw = json.dumps(data, ensure_ascii=False).encode("utf-8")
            except Exception:
                raw = str(data).encode("utf-8", "replace")
        size = len(raw)
        if not self.store_bodies:
            return None, size, False
        text = raw.decode("utf-8", errors="replace")
        if len(text) > self.body_limit:
            return text[: self.body_limit], size, True
        return text, size, False

    # ── summary + export ───────────────────────────────────────────────────

    def summary(self) -> dict:
        txs = self.transactions
        by_method: dict[str, int] = {}
        by_kind: dict[str, int] = {}
        by_status: dict[str, int] = {}
        down = up = 0
        errors = 0
        redirects = 0
        slowest: list[tuple[float, int]] = []

        for tx in txs:
            by_method[tx.method] = by_method.get(tx.method, 0) + 1
            by_kind[tx.kind] = by_kind.get(tx.kind, 0) + 1
            if tx.status is not None:
                by_status[str(tx.status)] = by_status.get(str(tx.status), 0) + 1
            else:
                by_status["error"] = by_status.get("error", 0) + 1
            down += tx.resp_body_size or 0
            up += tx.req_body_size or 0
            if tx.error:
                errors += 1
            redirects += len(tx.redirects)
            t = tx.t_total or (tx.wall_ms / 1000.0)
            slowest.append((t, tx.id))

        slowest.sort(reverse=True)
        ok = [t for t in txs if t.status is not None and t.status < 400]

        return {
            "total_transactions": len(txs),
            "successful": len(ok),
            "failed": errors,
            "redirect_hops": redirects,
            "bytes_downloaded": down,
            "bytes_uploaded": up,
            "bytes_downloaded_human": human_bytes(down),
            "bytes_uploaded_human": human_bytes(up),
            "by_method": dict(sorted(by_method.items())),
            "by_kind": dict(sorted(by_kind.items(), key=lambda kv: -kv[1])),
            "by_status": dict(sorted(by_status.items())),
            "slowest_requests": [
                {"id": tid, "total_ms": round(t * 1000.0, 2)} for t, tid in slowest[:5]
            ],
            "wall_clock_ms": round((time.time() - self.t0) * 1000.0, 2),
        }

    def waterfall(self, width: int = 40) -> list[dict]:
        """A simple relative-timing waterfall derived from libcurl timings."""
        out = []
        base = min((tx.started_at for tx in self.transactions), default=self.t0)
        span = max((tx.started_at - base) + (tx.t_total or 0) for tx in self.transactions)
        span = max(span, 1e-6)
        for tx in self.transactions:
            off = (tx.started_at - base) / span
            dur = (tx.t_total or (tx.wall_ms / 1000.0)) / span
            cells = [" "] * width
            start = int(off * width)
            end = min(width, max(start + 1, int((off + dur) * width)))
            for i in range(start, end):
                cells[i] = "█"
            out.append({"id": tx.id, "bar": "".join(cells), "total_ms": round((tx.t_total or 0) * 1000, 2)})
        return out

    def render_summary(self, extra: Optional[dict] = None) -> None:
        c = self.c
        s = self.summary()
        self._print()
        self._print(c.dim("═" * 78))
        self._print(c.bold("CAPTURE SUMMARY"))
        self._print(c.dim("─" * 78))
        self._print(f"  transactions   {c.bold(str(s['total_transactions']))}   "
                    f"({c.green(str(s['successful']))} ok / {c.red(str(s['failed']))} failed)")
        self._print(f"  redirects      {s['redirect_hops']}")
        self._print(f"  downloaded     {s['bytes_downloaded_human']}   "
                    f"uploaded {s['bytes_uploaded_human']}")
        self._print(f"  wall clock     {human_ms(s['wall_clock_ms'] / 1000.0)}")
        self._print()
        self._print("  " + c.dim("by method  ") +
                    "  ".join(f"{k}={v}" for k, v in s["by_method"].items()))
        self._print("  " + c.dim("by kind    ") +
                    "  ".join(f"{k}={v}" for k, v in s["by_kind"].items()))
        self._print("  " + c.dim("by status  ") +
                    "  ".join(f"{k}={v}" for k, v in s["by_status"].items()))
        if s["slowest_requests"]:
            self._print()
            self._print("  " + c.dim("slowest    ") +
                        "  ".join(f"#{r['id']}={r['total_ms']}ms" for r in s["slowest_requests"]))
        if extra:
            self._print()
            for k, v in extra.items():
                self._print("  " + c.dim(f"{k:<13}") + str(v))
        self._print(c.dim("═" * 78))

    def to_document(self, page: Optional[dict] = None) -> dict:
        return {
            "format": "glassbrowser.capture/1",
            "capture": {
                "id": uuid.uuid4().hex,
                "target_url": self.target_url,
                "impersonate": self.impersonate,
                "user_agent": self.user_agent,
                "generated_at": datetime.now(timezone.utc).isoformat(),
            },
            "summary": self.summary(),
            "waterfall": self.waterfall(),
            "transactions": [tx.to_dict() for tx in self.transactions],
            "page": page or {},
            "console": [
                {"t_s": round(e.t, 3), "channel": e.channel, "message": e.message}
                for e in self.events
            ],
        }

    def write_json(self, path: str, page: Optional[dict] = None) -> str:
        doc = self.to_document(page)
        d = os.path.dirname(os.path.abspath(path))
        if d:
            os.makedirs(d, exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(doc, f, indent=2, ensure_ascii=False, default=str)
        return path
