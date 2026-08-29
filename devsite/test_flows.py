"""
test_flows.py — verification suite for the flow engine.

Needs devsite/flowsite.py listening on 127.0.0.1:8901 (it validates every token,
so a passing test proves propagation really happened, not just that no exception
was raised).
"""

import asyncio
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from glassbrowser import GlassBrowser, Recorder
from glassbrowser.flows import (
    FlowSpec, FlowRunner, Poll, Step, extract_value, infer_flow, load_flow, render,
)

MOCK = "http://127.0.0.1:8901"
passed, failed = [], []


def check(name, cond, detail=""):
    (passed if cond else failed).append(name)
    print(f"{'PASS' if cond else 'FAIL'}  {name}" + (f"  [{detail}]" if detail else ""))


def quiet():
    return Recorder(echo=False, color=False)


def mock_flow(**over):
    spec = load_flow(os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                                  "flows", "perchance-image.flow.json"))
    spec.vars["host"] = MOCK
    spec.vars["apiHost"] = MOCK
    spec.vars.update(over)
    for s in spec.steps:
        if s.poll:
            s.poll = Poll(until="$.status == completed", interval=0.05, max=12)
    return spec


# ══════════════════════════════════════════════════════════════════
# templating
# ══════════════════════════════════════════════════════════════════
def t_render():
    check("var substitution", render("{a}/x", {"a": "http://h"}) == "http://h/x")
    check("nested dict", render({"k": "{a}"}, {"a": "v"}) == {"k": "v"})
    check("nested list", render(["{a}", 1], {"a": "v"}) == ["v", 1])
    check("exact match preserves int", render("{n}", {"n": -1}) == -1)
    check("exact match preserves bool", render("{b}", {"b": True}) is True)
    check("embedded stringifies int", render("seed={n}", {"n": -1}) == "seed=-1")
    check("random() shape", render("{random()}", {}).startswith("0."))
    check("random(4) length", len(render("{random(4)}", {})) == 6)
    check("timestamp() is ms", len(render("{timestamp()}", {})) == 13)
    check("uuid() shape", len(render("{uuid()}", {})) == 36)
    check("hex(8) shape", len(render("{hex(8)}", {})) == 8)
    check("two vars in one string", render("{a}-{b}", {"a": "1", "b": "2"}) == "1-2")
    try:
        render("{missing}", {})
        check("missing var raises", False)
    except KeyError as e:
        check("missing var raises", "missing" in str(e), str(e))
    try:
        render("{nope()}", {})
        check("unknown fn raises", False)
    except ValueError:
        check("unknown fn raises", True)


# ══════════════════════════════════════════════════════════════════
# extraction
# ══════════════════════════════════════════════════════════════════
def t_extract():
    body = '{"status":"ok","userKey":"abc123","nested":{"t":"v"},"arr":[{"z":9}]}'
    check("$.userKey", extract_value(body, "$.userKey") == "abc123")
    check("$.status", extract_value(body, "$.status") == "ok")
    check("$.nested.t", extract_value(body, "$.nested.t") == "v")
    check("$.arr[0].z", extract_value(body, "$.arr[0].z") == "9")
    check("missing path -> None", extract_value(body, "$.nope") is None)
    check("text -> whole body", extract_value("  tok  ", "text") == "tok")
    check("regex capture group", extract_value("id=42;end", "regex:id=(\\d+)") == "42")
    check("regex no group", extract_value("abc", "regex:b") == "b")
    check("regex no match -> None", extract_value("abc", "regex:zzz") is None)
    check("bad json -> None", extract_value("not json", "$.a") is None)


# ══════════════════════════════════════════════════════════════════
# end-to-end flow against the validating mock
# ══════════════════════════════════════════════════════════════════
async def t_flow_runs():
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        out = await FlowRunner(b).run(mock_flow(prompt="a cute booy"))
    v = out["vars"]

    check("adAccessCode extracted (64 hex)", len(v.get("adAccessCode", "")) == 64, str(len(v.get("adAccessCode", ""))))
    check("userKey extracted from $.userKey", len(v.get("userKey", "")) == 64)
    check("imageToken extracted from poll", v.get("imageToken", "").startswith("v1."), str(v.get("imageToken"))[:30])

    kinds = [t.kind for t in rec.transactions]
    check("all steps ran", len(rec.transactions) >= 5, str(len(rec.transactions)))
    check("no transaction errored", all(t.error is None for t in rec.transactions),
          str([t.error for t in rec.transactions if t.error]))
    # the mock 403s on any token mismatch, so 200 everywhere proves propagation
    check("every step returned 200", all(t.status == 200 for t in rec.transactions),
          str([(t.status, t.url[:40]) for t in rec.transactions if t.status != 200]))

    gen = next(t for t in rec.transactions if "/api/generate" in t.url)
    check("generate is POST", gen.method == "POST")
    check("userKey in generate query", v["userKey"] in gen.url)
    check("adAccessCode in generate query", v["adAccessCode"] in gen.url)
    sent = json.loads(gen.req_body)
    check("userKey in generate BODY too", sent["userKey"] == v["userKey"])
    check("adAccessCode in generate BODY too", sent["adAccessCode"] == v["adAccessCode"])
    check("prompt in body", sent["prompt"] == "a cute booy", sent["prompt"])
    check("seed kept as int (not string)", sent["seed"] == -1 and isinstance(sent["seed"], int),
          f"{sent['seed']!r} {type(sent['seed']).__name__}")
    check("guidanceScale kept as int", isinstance(sent["guidanceScale"], int), repr(sent["guidanceScale"]))
    check("content-type is text/plain (as the site does)",
          "text/plain" in (gen.req_headers.get("Content-Type") or ""), gen.req_headers.get("Content-Type"))

    dl = next(t for t in rec.transactions if "downloadTemporaryImage" in t.url)
    check("download used the extracted token", v["imageToken"] in dl.url)
    check("download returned PNG bytes", dl.resp_body_encoding == "binary-omitted", dl.resp_body_encoding)
    check("download sha256 recorded", bool(dl.resp_sha256))

    polls = [t for t in rec.transactions if "getUserQueuePosition" in t.url]
    check("queue polled more than once", len(polls) > 1, str(len(polls)))


async def t_flow_bad_prompt():
    """Mock rejects an empty prompt with 400 -> flow must abort, not crash."""
    rec = quiet()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        out = await FlowRunner(b).run(mock_flow(prompt=""))
    gen = next(t for t in rec.transactions if "/api/generate" in t.url)
    check("400 surfaced, not swallowed", gen.status == 400, str(gen.status))
    check("flow aborted after failure", not any("downloadTemporaryImage" in t.url for t in rec.transactions))
    check("no imageToken produced", "imageToken" not in out["vars"])


# ══════════════════════════════════════════════════════════════════
# HAR inference against the real 29MB Chrome capture
# ══════════════════════════════════════════════════════════════════
HAR = "/tmp/chrome-real.json"


def t_infer():
    if not os.path.exists(HAR):
        check("real HAR available", False, f"{HAR} missing")
        return
    spec = infer_flow(json.load(open(HAR)))
    ids = [s.id for s in spec.steps]

    check("found getAccessCodeForAdPoweredStuff", "getAccessCodeForAdPoweredStuff" in ids)
    check("found verifyUser", "verifyUser" in ids)
    check("found generate", "generate" in ids)
    check("found getUserQueuePosition", "getUserQueuePosition" in ids)
    check("found downloadTemporaryImage", any("downloadTemporaryImage" in i for i in ids), str(ids))

    vu = next(s for s in spec.steps if s.id == "verifyUser")
    check("verifyUser extracts userKey via $.userKey", vu.extract.get("userKey") == "$.userKey", str(vu.extract))
    ac = next(s for s in spec.steps if s.id == "getAccessCodeForAdPoweredStuff")
    check("access code extracted as text", ac.extract.get("getAccessCodeForAdPoweredStuffToken") == "text")

    gen = next(s for s in spec.steps if s.id == "generate")
    check("generate URL templated with {userKey}", "{userKey}" in gen.url, gen.url[:90])
    check("generate URL templated with {requestId()}", "{requestId()}" in gen.url)
    check("generate body has prompt", isinstance(gen.body, dict) and "prompt" in gen.body)
    check("generate body userKey templated", gen.body.get("userKey") == "{userKey}")
    check("generate is POST", gen.method == "POST")

    qp = next(s for s in spec.steps if s.id == "getUserQueuePosition")
    check("queue marked as poll", qp.poll is not None)
    check("queue interval ~4.6s (from HAR timing)", 3.0 < qp.poll.interval < 7.0, str(qp.poll.interval))

    check("ad hosts filtered out", not any("vlitag" in s.url or "clarity" in s.url for s in spec.steps))
    check("cdn-cgi telemetry filtered out", not any("/cdn-cgi/" in s.url for s in spec.steps))

    d = spec.to_dict()
    rt = FlowSpec.from_dict(d)
    check("spec round-trips through JSON", len(rt.steps) == len(spec.steps), f"{len(rt.steps)} vs {len(spec.steps)}")
    check("round-trip keeps poll", next(s for s in rt.steps if s.id == "getUserQueuePosition").poll is not None)
    check("round-trip keeps extract", next(s for s in rt.steps if s.id == "verifyUser").extract.get("userKey") == "$.userKey")


# ══════════════════════════════════════════════════════════════════
# capture document
# ══════════════════════════════════════════════════════════════════
async def t_capture_doc():
    rec = quiet()
    spec = mock_flow()
    async with GlassBrowser(recorder=rec, depth=0) as b:
        out = await FlowRunner(b).run(spec)
    path = rec.write_json("/tmp/flow-test.json", {"flow": spec.to_dict(), "vars": out["vars"]})
    d = json.load(open(path))
    check("flow capture is valid JSON", d["format"] == "glassbrowser.capture/1")
    check("flow spec embedded", d["page"]["flow"]["name"] == "perchance-image")
    check("vars embedded", d["page"]["vars"]["imageToken"].startswith("v1."))
    check("flow events in console log", any(e["channel"] == "flow" for e in d["console"]))
    check("transactions recorded", len(d["transactions"]) >= 5)


async def main():
    print("── t_render ──────────────────────────"); t_render()
    print("\n── t_extract ─────────────────────────"); t_extract()
    print("\n── t_flow_runs ───────────────────────"); await t_flow_runs()
    print("\n── t_flow_bad_prompt ─────────────────"); await t_flow_bad_prompt()
    print("\n── t_infer ───────────────────────────"); t_infer()
    print("\n── t_capture_doc ─────────────────────"); await t_capture_doc()

    print(f"\n{'═' * 66}")
    print(f"RESULT: {len(passed)} passed, {len(failed)} failed")
    if failed:
        print("FAILED:")
        for f in failed:
            print("  -", f)
    print("═" * 66)
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
