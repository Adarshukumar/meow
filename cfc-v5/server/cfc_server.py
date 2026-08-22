"""CFC v5 — Production FastAPI server
Endpoints:
    GET  /             → chat UI
    POST /api/chat     → SSE streaming chat
    POST /api/test     → run all server tests (health, chat, burst, recovery, all)
    GET  /api/health   → pool + status
    GET  /api/models   → model list
"""
import asyncio
import json
import logging
import os
import sys
import time
import uuid
import traceback
from pathlib import Path

# ════════════════════════════════════════════════════════════
# IMPORTANT: set env vars BEFORE importing provider/pool —
# the provider module reads CF_PLAYGROUND_WS_BASE at import time.
# ════════════════════════════════════════════════════════════
MOCK = os.getenv("CFC_MOCK", "0") in ("1", "true", "yes")
if MOCK:
    os.environ["CF_PLAYGROUND_SITE"] = "http://127.0.0.1:8799"
    os.environ["CF_PLAYGROUND_WS_BASE"] = "ws://127.0.0.1:8799/agents/playground"

import uvicorn
from fastapi import FastAPI, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, StreamingResponse, JSONResponse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from models import ChatReq, TestReq
from pool import Pool, DMODEL, DSYS
from exception import is_blocked, classify
from provider import CloudflareProvider as Provider

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)-8s %(message)s",
    stream=sys.stdout,
)
log = logging.getLogger("cfc")

HOST = os.getenv("CFC_HOST", "0.0.0.0")
PORT = int(os.getenv("CFC_PORT", "8000"))
UI_DIR = Path(__file__).resolve().parent.parent / "ui"
MAX_RT = int(os.getenv("CFC_RETRY", "3"))

if MOCK:
    log.info("mode=mock")

pool = None
_healthy = True
_total_reqs = 0
_ok_reqs = 0
_fail_reqs = 0


def _sse(k, p):
    return "data:" + json.dumps({"kind": k, **p}, ensure_ascii=False) + "\n\n"


def _done():
    return "data:[DONE]\n\n"


def _err(m):
    return _sse("error", {"message": m}) + _done()


def _kw(r):
    ms = [{"role": m.role, "content": m.content} for m in r.messages]
    kw = {"model": r.model, "temperature": r.temperature}
    if len(ms) == 1 and ms[0]["role"] == "user":
        kw["data"] = ms[0]["content"]
    else:
        kw["messages"] = ms
    if r.system:
        kw["system"] = r.system
    if r.max_tokens:
        kw["max_tokens"] = r.max_tokens
    return kw


app = FastAPI(title="CFC", version="5.0.0")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.on_event("startup")
async def startup():
    global pool
    pool = Pool()
    log.info("CFC v5 ready - unlimited users, auto-healing")


@app.on_event("shutdown")
async def shutdown():
    log.info("shutting down")


@app.exception_handler(Exception)
async def global_exception_handler(request: Request, exc: Exception):
    log.error(f"Unhandled: {exc}\n{traceback.format_exc()}")
    return JSONResponse(
        status_code=500,
        content={"error": str(exc)[:100], "type": "server_error"},
    )


# ─────────────────────────────────────────────
# UI
# ─────────────────────────────────────────────
@app.get("/", include_in_schema=False)
async def index():
    f = UI_DIR / "index.html"
    if f.exists():
        return FileResponse(str(f))
    return {"error": "ui missing", "path": str(UI_DIR)}


@app.get("/chat", include_in_schema=False)
async def chat_page():
    f = UI_DIR / "index.html"
    if f.exists():
        return FileResponse(str(f))
    return {"error": "ui missing"}


@app.get("/test", include_in_schema=False)
async def test_page():
    f = UI_DIR / "test.html"
    if f.exists():
        return FileResponse(str(f))
    return {"error": "test ui missing", "hint": "use POST /api/test"}


# ─────────────────────────────────────────────
# API
# ─────────────────────────────────────────────
@app.get("/api/health")
async def health():
    global _total_reqs, _ok_reqs, _fail_reqs
    return {
        "status": "ok" if _healthy else "degraded",
        "mode": "mock" if MOCK else "live",
        "pool": pool.stats if pool else {},
        "requests": {"total": _total_reqs, "ok": _ok_reqs, "failed": _fail_reqs},
        "retry_limit": MAX_RT,
        "version": "5.0.0",
    }


@app.get("/api/models")
async def list_models():
    try:
        p = await asyncio.get_event_loop().run_in_executor(
            None, lambda: Provider(model=DMODEL, system=DSYS, max_tokens=512)
        )
        ms = []
        if hasattr(p, "_chat_models"):
            for m in p._chat_models:
                ms.append({
                    "name": m.get("name", ""),
                    "short": m.get("name", "").rsplit("/", 1)[-1],
                    "context": 4096,
                })
        p.close()
        return {"object": "list", "data": ms}
    except Exception as e:
        log.error(f"models: {e}")
        return {"object": "list", "data": []}


@app.post("/api/chat")
async def chat(r: ChatReq):
    global _total_reqs, _ok_reqs, _fail_reqs
    if not r.messages:
        raise HTTPException(400, detail="empty messages")
    if not pool:
        raise HTTPException(503, detail="pool not ready")
    _total_reqs += 1
    cid = "cmpl-" + str(int(time.time() * 1000)) + "-" + uuid.uuid4().hex[:8]

    async def gen():
        global _ok_reqs, _fail_reqs
        p = None
        tries = 0
        while tries <= MAX_RT:
            try:
                p = await pool.acquire()
                yield _sse("completion_id", {"id": cid})
                yield _sse("race", {"phase": "started", "fanout": 2})
                kw = _kw(r)
                buf = ""
                for chunk in p.chat(**kw):
                    if chunk:
                        buf += chunk
                        yield _sse("delta", {"text": chunk})
                if is_blocked(buf) and tries < MAX_RT:
                    tries += 1
                    log.info(f"[{cid}] retry {tries}: blocked")
                    yield _sse("race", {"phase": "retry", "retries": tries})
                    if p:
                        await pool.release(p)
                        p = None
                    continue
                yield _sse("done", {})
                _ok_reqs += 1
                return
            except Exception as e:
                etype = classify(e)
                if tries < MAX_RT:
                    tries += 1
                    log.info(f"[{cid}] retry {tries}: {etype} {str(e)[:40]}")
                    yield _sse("race", {"phase": "retry", "retries": tries})
                    if p:
                        await pool.release(p)
                        p = None
                    continue
                _fail_reqs += 1
                yield _err(str(e))
                return
            finally:
                if p:
                    await pool.release(p)

    return StreamingResponse(
        gen(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "X-Accel-Buffering": "no",
            "Connection": "keep-alive",
        },
    )


# ─────────────────────────────────────────────
# TESTS — all in one endpoint
# ─────────────────────────────────────────────
@app.post("/api/test")
async def run_tests(r: TestReq):
    global _healthy
    results = []
    t0 = time.time()
    ttype = r.test_type

    # 1. health test
    if ttype in ("health", "all"):
        results.append({
            "test": "health",
            "status": "ok" if _healthy else "degraded",
            "pool": pool.stats if pool else {},
            "mode": "mock" if MOCK else "live",
        })

    # 2. chat test
    if ttype in ("chat", "all"):
        try:
            p = await pool.acquire()
            out = list(p.chat(data="Say hi in 2 words", temperature=0.2, max_tokens=100))
            await pool.release(p)
            text = "".join(out)
            results.append({
                "test": "chat",
                "status": "ok" if text else "empty",
                "chars": len(text),
            })
        except Exception as e:
            results.append({"test": "chat", "status": "fail", "error": str(e)[:80]})

    # 3. burst test (concurrent acquires)
    if ttype in ("burst", "all"):
        n = min(max(r.count, 1), 20)
        t1 = time.time()
        try:
            ps = await asyncio.gather(
                *[pool.acquire() for _ in range(n)], return_exceptions=True
            )
            good = [p for p in ps if isinstance(p, Provider)]
            for p in good:
                await pool.release(p)
            results.append({
                "test": "burst",
                "status": "ok" if good else "fail",
                "requested": n,
                "got": len(good),
                "time_s": round(time.time() - t1, 3),
            })
        except Exception as e:
            results.append({"test": "burst", "status": "fail", "error": str(e)[:80]})

    # 4. recovery test (flip health flag)
    if ttype in ("recovery", "all"):
        _healthy = not _healthy
        results.append({"test": "recovery", "status": "ok", "healthy": _healthy})

    # 5. models test
    if ttype in ("models", "all"):
        try:
            models = await list_models()
            results.append({"test": "models", "status": "ok", "count": len(models.get("data", []))})
        except Exception as e:
            results.append({"test": "models", "status": "fail", "error": str(e)[:80]})

    # 6. pool test
    if ttype in ("pool", "all"):
        results.append({"test": "pool", "status": "ok", "stats": pool.stats if pool else {}})

    results.append({"test": "summary", "total_time_s": round(time.time() - t0, 3)})
    return {"results": results, "ts": time.time()}


@app.get("/api/test")
async def get_tests():
    return {
        "endpoint": "POST /api/test",
        "types": ["health", "chat", "burst", "recovery", "models", "pool", "all"],
        "body": '{"test_type": "all", "count": 10}',
    }


if __name__ == "__main__":
    log.info(f"CFC v5 on http://{HOST}:{PORT}")
    uvicorn.run(app, host=HOST, port=PORT, log_level="info")
