"""
flows.py — replay multi-step API chains that a page's JavaScript would normally run.

GlassBrowser does not execute JavaScript, so a JS-driven site (token handshake ->
action -> polling -> download) shows up as static resources only. This module
closes that gap WITHOUT a JS engine:

  * `infer_flow(har)` reads a real Chrome HAR and reconstructs the chain —
    which endpoint mints each token, which later request consumes it, which
    endpoints are polled, and what the parameter templates look like.

  * `FlowRunner` executes a FlowSpec for real, propagating extracted values into
    later requests, polling until a condition holds, and capturing every hop
    through the normal GlassBrowser recorder.

Template syntax inside URLs and bodies:
    {name}          a variable from vars / a previous step's extract
    {random()}      0.<16 random digits>, like JS Math.random()
    {random(8)}     8 random digits
    {timestamp()}   epoch milliseconds
    {uuid()}        uuid4
    {cachebust()}   alias for random()
"""

from __future__ import annotations

import json
import os
import random
import re
import string
import time
import uuid as _uuid
from collections import Counter, defaultdict
from dataclasses import dataclass, field, asdict
from typing import Any, Optional
from urllib.parse import parse_qs, urlparse, urlsplit

# ─────────────────────────────────────────────────────────────────────────────
# templating
# ─────────────────────────────────────────────────────────────────────────────

_CALL_RE = re.compile(r"\{(\w+)\(([^)]*)\)\}")
_VAR_RE = re.compile(r"\{(\w+)\}")


def _gen(name: str, arg: str) -> str:
    arg = arg.strip()
    if name == "random":
        n = int(arg) if arg else 16
        return "0." + "".join(random.choices(string.digits, k=n))
    if name in ("cachebust", "requestId", "rand"):
        return _gen("random", arg)
    if name == "timestamp":
        return str(int(time.time() * 1000))
    if name == "uuid":
        return str(_uuid.uuid4())
    if name == "hex":
        n = int(arg) if arg else 64
        return "".join(random.choices("0123456789abcdef", k=n))
    if name == "counter":
        n = int(arg) if arg else 0
        return str(n)
    raise ValueError(f"unknown template function: {name}()")


def render(template: Any, vars: dict) -> Any:
    """Substitute {vars} and {fn()} calls. Works on str, dict, list recursively.

    A template that is EXACTLY one variable ("{seed}") preserves that variable's
    JSON type, so a spec declaring "seed": -1 sends the number -1, not "-1".
    Anything embedded in a larger string is stringified.
    """
    if isinstance(template, dict):
        return {k: render(v, vars) for k, v in template.items()}
    if isinstance(template, list):
        return [render(v, vars) for v in template]
    if not isinstance(template, str):
        return template

    def _call(m: re.Match) -> str:
        return _gen(m.group(1), m.group(2))

    out = _CALL_RE.sub(_call, template)

    # exact-match: keep the native type of the variable
    m = re.fullmatch(r"\{(\w+)\}", out)
    if m:
        key = m.group(1)
        if key not in vars:
            raise KeyError(f"flow variable {{{key}}} is not set")
        return vars[key]

    def _var(m: re.Match) -> str:
        key = m.group(1)
        if key not in vars:
            raise KeyError(f"flow variable {{{key}}} is not set")
        return str(vars[key])

    return _VAR_RE.sub(_var, out)


# ─────────────────────────────────────────────────────────────────────────────
# extraction
# ─────────────────────────────────────────────────────────────────────────────

def extract_value(body_text: str, spec: str) -> Optional[str]:
    """
    Pull a value out of a response body.

    spec forms:
        "$.userKey"          dotted path into JSON
        "$.a.b[0].c"         with list indices
        "text"               the whole body, stripped
        "regex:PATTERN"      first capture group (or whole match)
    """
    if spec == "text":
        return (body_text or "").strip()

    if spec.startswith("regex:"):
        m = re.search(spec[len("regex:"):], body_text or "", re.S)
        if not m:
            return None
        return (m.group(1) if m.groups() else m.group(0)).strip()

    if spec.startswith("$"):
        try:
            node: Any = json.loads(body_text)
        except Exception:
            return None
        for part in spec[1:].split("."):
            if not part:
                continue
            idx = None
            m = re.match(r"^([^\[]*)((?:\[\d+\])*)$", part)
            if m:
                part, idxs = m.group(1), m.group(2)
                if part:
                    if not isinstance(node, dict) or part not in node:
                        return None
                    node = node[part]
                for im in re.finditer(r"\[(\d+)\]", idxs):
                    idx = int(im.group(1))
                    if not isinstance(node, list) or idx >= len(node):
                        return None
                    node = node[idx]
            else:
                return None
        if isinstance(node, (dict, list)):
            return json.dumps(node, ensure_ascii=False)
        return str(node)

    return None


# ─────────────────────────────────────────────────────────────────────────────
# the spec
# ─────────────────────────────────────────────────────────────────────────────

@dataclass
class Poll:
    until: str = ""            # e.g. "$.status != queued"  (empty = poll `max` times)
    interval: float = 2.0
    max: int = 30
    jitter: float = 0.0


@dataclass
class Step:
    id: str
    method: str = "GET"
    url: str = ""
    body: Any = None                 # dict/list -> JSON, str -> raw
    content_type: Optional[str] = None
    headers: dict = field(default_factory=dict)
    extract: dict = field(default_factory=dict)   # var name -> spec
    poll: Optional[Poll] = None
    optional: bool = False           # failure does not abort the flow
    note: str = ""

    def to_dict(self) -> dict:
        d = asdict(self)
        if d["poll"] is None:
            d.pop("poll")
        for k in ("body", "headers", "extract", "content_type", "note", "optional"):
            if not d.get(k):
                d.pop(k, None)
        return d


@dataclass
class FlowSpec:
    name: str = "flow"
    description: str = ""
    vars: dict = field(default_factory=dict)      # defaults / user inputs
    steps: list = field(default_factory=list)

    def to_dict(self) -> dict:
        return {
            "name": self.name,
            "description": self.description,
            "vars": self.vars,
            "steps": [s.to_dict() for s in self.steps],
        }

    @classmethod
    def from_dict(cls, d: dict) -> "FlowSpec":
        steps = []
        for s in d.get("steps", []):
            s = dict(s)
            p = s.pop("poll", None)
            steps.append(Step(poll=Poll(**p) if p else None, **s))
        return cls(
            name=d.get("name", "flow"),
            description=d.get("description", ""),
            vars=d.get("vars", {}) or {},
            steps=steps,
        )


def load_flow(path: str) -> FlowSpec:
    with open(path, encoding="utf-8") as f:
        return FlowSpec.from_dict(json.load(f))


# ─────────────────────────────────────────────────────────────────────────────
# the runner
# ─────────────────────────────────────────────────────────────────────────────

_COND_RE = re.compile(r"^\s*(\$\S+|text)\s*(==|!=)\s*(.+?)\s*$")


def _check_until(body_text: str, expr: str) -> bool:
    m = _COND_RE.match(expr or "")
    if not m:
        return True
    path, op, want = m.group(1), m.group(2), m.group(3).strip().strip("'\"")
    got = extract_value(body_text, path)
    if got is None:
        return op == "!="
    return (got == want) if op == "==" else (got != want)


class FlowRunner:
    """Executes a FlowSpec against a live GlassBrowser, capturing everything."""

    def __init__(self, browser, verbose: bool = True) -> None:
        self.b = browser
        self.rec = browser.rec
        self.verbose = verbose
        self.vars: dict = {}
        self.results: dict[str, dict] = {}

    def _log(self, msg: str) -> None:
        self.rec.log("flow", msg)

    async def run(self, spec: FlowSpec, overrides: Optional[dict] = None) -> dict:
        self.vars = dict(spec.vars or {})
        self.vars.update(overrides or {})
        self.results = {}

        self.rec.header(f"FLOW  {spec.name}  ({len(spec.steps)} steps)")
        if spec.description:
            self._log(spec.description)

        for step in spec.steps:
            ok = await self._run_step(step)
            if not ok and not step.optional:
                self._log(f"step '{step.id}' failed — aborting flow")
                break

        return {"vars": self.vars, "results": self.results}

    async def _run_step(self, step: Step) -> bool:
        try:
            url = render(step.url, self.vars)
        except KeyError as e:
            self._log(f"step '{step.id}' cannot render URL: {e}")
            return False

        body = render(step.body, self.vars) if step.body is not None else None
        headers = {k: render(v, self.vars) for k, v in (step.headers or {}).items()}
        if step.content_type:
            headers["Content-Type"] = step.content_type

        self.rec.header(f"FLOW STEP  {step.id}  {step.method} {url[:90]}")
        if step.note:
            self._log(step.note)

        attempts = 1 if not step.poll else max(1, step.poll.max)
        tx = None
        for i in range(attempts):
            tx = await self.b.xhr(
                step.method, url,
                data=None,
                json=body if isinstance(body, (dict, list)) else None,
                headers=headers,
            )
            # raw string bodies (perchance sends JSON as text/plain) go via data=
            if tx.status is None and isinstance(body, str):
                tx = await self.b.xhr(step.method, url, data=body.encode(), headers=headers)

            if tx.status is not None and tx.status < 400:
                self._extract(step, tx)
                if not step.poll or _check_until(tx.resp_body or "", step.poll.until):
                    if step.poll and i:
                        self._log(f"condition met after {i + 1} polls")
                    return True

            if not step.poll:
                break
            if i + 1 < attempts:
                delay = step.poll.interval
                if step.poll.jitter:
                    delay += random.uniform(0, step.poll.jitter)
                await self._sleep(delay)

        self._log(f"step '{step.id}' ended status={tx.status if tx else None} err={tx.error if tx else '?'}")
        return bool(tx and tx.status is not None and tx.status < 400)

    async def _sleep(self, seconds: float) -> None:
        import asyncio
        await asyncio.sleep(seconds)

    def _extract(self, step: Step, tx) -> None:
        for name, spec in (step.extract or {}).items():
            val = extract_value(tx.resp_body or "", spec)
            if val is None:
                self._log(f"  extract '{name}' via {spec!r} -> NOT FOUND")
            else:
                self.vars[name] = val
                shown = val if len(val) <= 48 else val[:24] + "…" + val[-12:]
                self._log(f"  extract '{name}' = {shown}")
            self.results[step.id] = {"status": tx.status, "vars": dict(self.vars)}


# ─────────────────────────────────────────────────────────────────────────────
# HAR inference
# ─────────────────────────────────────────────────────────────────────────────

_TOKENISH = re.compile(r"^[A-Za-z0-9_\-\.]{16,}$")
_SKIP_HOSTS = ("google-analytics", "doubleclick", "googlesyndication", "facebook.com",
               "clarity.ms", "hotjar", "segment.io", "amplitude", "sentry",
               "vlitag.com", "seedtag.com", "pbstck.com", "quantumdex.io",
               "creativecdn.com", "sparteo.com", "richaudience.com", "pubpowerplatform")
_SKIP_PATHS = ("/cdn-cgi/", "/.well-known/", "/g/collect", "/beacon")


def _hdrs(entry: dict, side: str = "request") -> dict:
    return {h["name"].lower(): h["value"] for h in entry.get(side, {}).get("headers", [])}


def _body_text(entry: dict) -> str:
    return (entry.get("response", {}).get("content", {}).get("text") or "")


def _query_keys(url: str) -> list:
    return list(parse_qs(urlsplit(url).query, keep_blank_values=True).keys())


def _attach_extracts(step: "Step", text: str, live: dict, into: Optional[dict] = None) -> None:
    """Record which variables a response body mints for downstream steps."""
    target = into if into is not None else step.extract
    if not text:
        return
    if _TOKENISH.match(text):
        target.setdefault(live.get(text) or f"{step.id}Token", "text")
        return
    try:
        obj = json.loads(text)
    except Exception:
        return
    if isinstance(obj, dict):
        for k, v in obj.items():
            if isinstance(v, str) and v in live:
                target.setdefault(live[v], f"$.{k}")


def infer_flow(har: dict, max_steps: int = 24, include_trackers: bool = False,
               api_only: bool = True) -> FlowSpec:
    """
    Reconstruct an API flow from a real Chrome HAR.

    Strategy:
      1. Keep XHR/fetch/document entries on API-ish paths; drop ad/tracker noise.
      2. Find TOKEN PRODUCERS: responses whose body is a bare token or JSON whose
         values are later seen inside another request's URL or body.
      3. Rewrite those values in later requests as {tokenName} placeholders.
      4. Collapse repeated identical paths into a single polling step.
      5. Order steps by first-seen time.
    """
    entries = har.get("log", {}).get("entries", [])
    if not entries:
        raise ValueError("HAR has no log.entries")

    cand = []
    for e in entries:
        url = e["request"]["url"]
        host = urlparse(url).netloc
        if not include_trackers and any(s in host for s in _SKIP_HOSTS):
            continue
        path = urlsplit(url).path
        if any(p in path for p in _SKIP_PATHS):
            continue
        # api_only keeps the signal: JS-driven flows live behind /api/-style paths
        if api_only and "/api/" not in path:
            continue
        if e.get("_resourceType") not in ("fetch", "xhr", "document", "preflight"):
            continue
        cand.append(e)

    cand.sort(key=lambda e: e.get("startedDateTime", ""))

    # ── 1. token producers ─────────────────────────────────────────────────
    tokens: dict[str, str] = {}          # value -> var name
    for e in cand:
        text = _body_text(e).strip()
        if not text:
            continue
        path = urlsplit(e["request"]["url"]).path
        leaf = path.rsplit("/", 1)[-1] or "value"
        if _TOKENISH.match(text):
            tokens.setdefault(text, f"{leaf}Token")
            continue
        try:
            obj = json.loads(text)
        except Exception:
            continue
        if isinstance(obj, dict):
            for k, v in obj.items():
                if isinstance(v, str) and _TOKENISH.match(v):
                    tokens.setdefault(v, k)

    # ── 2. which tokens are actually consumed downstream ───────────────────
    consumed: set[str] = set()
    for e in cand:
        hay = e["request"]["url"]
        pd = e["request"].get("postData", {})
        if pd.get("text"):
            hay += "\n" + pd["text"]
        for val in tokens:
            if val in hay:
                consumed.add(val)

    live = {v: n for v, n in tokens.items() if v in consumed}

    # ── 3. build steps, collapsing polls ───────────────────────────────────
    seen_paths: dict[str, dict] = {}
    order: list[str] = []
    steps: list[Step] = []

    for e in cand:
        req = e["request"]
        raw_url = req["url"]
        method = req["method"]
        if method == "OPTIONS":
            continue

        # templated URL
        url = raw_url
        for val, name in sorted(live.items(), key=lambda kv: -len(kv[0])):
            url = url.replace(val, "{" + name + "}")
        # cache-buster style params become {cachebust()}
        url = re.sub(r"(__cacheBust|_cb|cacheBust|t)=[0-9.]{6,}", r"\1={cachebust()}", url)
        url = re.sub(r"(requestId)=[0-9.]{6,}", r"\1={requestId()}", url)

        base = urlsplit(raw_url)
        key = f"{method} {base.netloc}{base.path}"

        if key in seen_paths:
            prev = seen_paths[key]
            prev._count += 1
            prev._times.append(e.get("startedDateTime", ""))
            later = _body_text(e).strip()
            if later and not prev._body_seen:
                prev._body_seen = later
                _attach_extracts(prev, later, live)
            continue

        body: Any = None
        ctype = None
        pd = req.get("postData", {})
        if pd.get("text"):
            ctype = pd.get("mimeType") or _hdrs(e).get("content-type")
            txt = pd["text"]
            for val, name in sorted(live.items(), key=lambda kv: -len(kv[0])):
                txt = txt.replace(val, "{" + name + "}")
            try:
                body = json.loads(txt)
            except Exception:
                body = txt

        sid = base.path.rsplit("/", 1)[-1] or base.netloc.split(".")[0]
        sid = re.sub(r"[^A-Za-z0-9_]", "_", sid)

        # what does this step mint for later steps?
        text = _body_text(e).strip()
        extracts: dict[str, str] = {}
        _attach_extracts(Step(id=sid), text, live, extracts)

        step = Step(
            id=sid, method=method, url=url, body=body,
            content_type=ctype, extract=extracts,
        )
        step._count = 1
        step._times = [e.get("startedDateTime", "")]
        step._body_seen = text
        seen_paths[key] = step
        order.append(key)

    # ── 4. finalise, adding polls where a path repeated ────────────────────
    for key in order[:max_steps]:
        step = seen_paths[key]
        count = step._count
        times = step._times
        interval = 2.0
        if len(times) >= 2:
            try:
                from datetime import datetime
                ts = [datetime.fromisoformat(t.replace("Z", "+00:00")) for t in times[:8] if t]
                gaps = [(ts[i + 1] - ts[i]).total_seconds() for i in range(len(ts) - 1)]
                gaps = [g for g in gaps if 0 < g < 120]
                if gaps:
                    interval = round(sum(gaps) / len(gaps), 2)
            except Exception:
                pass
        if count > 2 and interval >= 0.5:
            step.poll = Poll(interval=interval, max=min(count, 40))
            step.note = f"polled {count}x in the recorded session (~{interval}s apart)"

        d = step.to_dict()
        steps.append(Step(
            id=d["id"], method=d["method"], url=d["url"],
            body=d.get("body"), content_type=d.get("content_type"),
            extract=d.get("extract", {}),
            poll=Poll(**d["poll"]) if d.get("poll") else None,
            note=d.get("note", ""),
        ))

    vars_needed: dict[str, str] = {}
    for s in steps:
        for m in _VAR_RE.finditer(json.dumps(s.to_dict())):
            vars_needed.setdefault(m.group(1), "")
    for fn in ("random", "requestId", "cachebust", "timestamp", "uuid"):
        vars_needed.pop(fn, None)

    return FlowSpec(
        name="inferred",
        description=(
            f"Inferred from a HAR with {len(entries)} entries. "
            f"{len(live)} token(s) propagated: {sorted(set(live.values()))}. "
            f"{len(steps)} steps after collapsing polls."
        ),
        vars=vars_needed,
        steps=steps,
    )


def infer_flow_from_file(path: str, **kw) -> FlowSpec:
    with open(path, encoding="utf-8") as f:
        return infer_flow(json.load(f), **kw)
