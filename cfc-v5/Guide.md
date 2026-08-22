# CFC v5 — Complete Project Guide

**Cloudflare Fast Chat v5** — a production-grade multi-user chat server
that talks to the real Cloudflare AI Playground using **pure Python**
(no browser, no Xvfb, no DrissionPage). It uses `curl_cffi` for Chrome
TLS fingerprint impersonation and streams responses as SSE.

---

## 🏗️ Architecture

```
                       ┌─────────────────────────────────────────┐
                       │            Provider Pool                │
                       │  zero pre-boot · batch spawn ×15        │
                       │  unlimited scale (MAXP = 999999)        │
                       │  auto-heal dead providers               │
                       └─────────────────────────────────────────┘
                              ▲ acquire             │ release
                              │                     ▼
  ┌─────────┐   POST /api/chat ┐    one chat turn   ┌──────────────────┐
  │  User   │──────────────────┤                    │   Cloudflare     │
  │ (browser│◄─── SSE stream ──┘                    │  AI Playground   │
  │   UI)   │                                       │  WebSocket       │
  └─────────┘                                       └──────────────────┘
```

### Key design decisions

| Decision | Why |
|----------|-----|
| Zero pre-boot | No wasted resources; first request triggers parallel batch spawn |
| Batch spawn (×15) | All providers boot simultaneously via `asyncio.gather` (~2s) |
| Unlimited MAXP | `999999` — effectively no user cap; server never rejects users |
| Auto-retry (×3) | Connection resets, blocked answers, timeouts retry automatically |
| Error classification | `exception.py` detects reset / blocked / timeout / unknown |
| SSE streaming | `completion_id → race → delta* → [DONE]` |
| No sticky sessions | Every request is independent; no user tracking |
| Global exception handler | Any unhandled error returns JSON 500 instead of crashing |

---

## 📁 File Structure

```
cfc-v5/
├── server/
│   ├── cfc_server.py     ★ Main FastAPI server (all endpoints, SSE, retry)
│   ├── provider.py       ★ Cloudflare WS client (curl_cffi, full protocol)
│   ├── pool.py            Zero pre-boot pool, parallel batch spawn
│   ├── models.py           Pydantic request schemas
│   ├── exception.py        Centralized error classification
│   └── api.py              Programmatic client (CFCClient)
├── ui/
│   ├── index.html          Claude-like chat interface (served at / and /chat)
│   └── test.html           Test panel UI (served at /test)
├── extra/
│   └── console.py          Advanced CLI console
└── Guide.md               This file
```

---

## 🚀 Quick Start

```bash
# 1. Install dependencies
pip install fastapi uvicorn pydantic curl_cffi websocket-client websockets

# 2. Start the offline mock (optional — for testing without network)
python3 /home/user/LS/mock.py &
#   or from the original repo: python3 mock.py &

# 3. Start the server
cd /home/user/cfc-v5

#   Live mode (real Cloudflare):
python3 server/cfc_server.py

#   Mock mode (offline demo):
CFC_MOCK=1 python3 server/cfc_server.py

# 4. Open the UI
#   → http://localhost:8000/        (chat UI)
#   → http://localhost:8000/chat    (same chat UI)
#   → http://localhost:8000/test    (test panel UI)
```

---

## 🔌 API Endpoints

### `GET /` — Chat UI
Serves `ui/index.html` (Claude-like interface).

### `GET /chat` — Chat UI (alias)
Same as `/`.

### `GET /test` — Test UI
Serves the test panel (if present).

### `GET /api/health` — Health & status
```json
{
  "status": "ok",
  "mode": "mock",
  "pool": {"hot": 15, "active": 0, "created": 15, "released": 6, "failures": 0},
  "requests": {"total": 10, "ok": 9, "failed": 1},
  "retry_limit": 3,
  "version": "5.0.0"
}
```

### `GET /api/models` — Available models
```json
{
  "object": "list",
  "data": [
    {"name": "@cf/zai-org/glm-4.7-flash", "short": "glm-4.7-flash", "context": 4096},
    {"name": "@cf/moonshotai/kimi-k2.5", "short": "kimi-k2.5", "context": 4096}
  ]
}
```

### `POST /api/chat` — Streaming chat
**Request:**
```json
{
  "messages": [{"role": "user", "content": "Say hi"}],
  "model": "@cf/moonshotai/kimi-k2.5",
  "temperature": 0.7,
  "system": "optional system prompt",
  "max_tokens": 512
}
```
**Response (SSE):**
```
data:{"kind":"completion_id","id":"cmpl-..."}
data:{"kind":"race","phase":"started","fanout":2}
data:{"kind":"delta","text":"Hello"}
data:{"kind":"delta","text":" world"}
data:{"kind":"done"}
data:[DONE]
```

### `POST /api/test` — All server tests
**Request body:** `{"test_type": "all", "count": 5}`

| test_type | What it checks |
|-----------|----------------|
| `health`  | Server status, pool, mode |
| `chat`    | End-to-end chat request works |
| `burst`   | N concurrent provider acquires (count) |
| `recovery`| Flip health flag (simulate degradation) |
| `models`  | Model list fetch works |
| `pool`    | Pool statistics |
| `all`     | Run every test above |

**Example:**
```bash
curl -X POST http://localhost:8000/api/test \
  -H "Content-Type: application/json" \
  -d '{"test_type":"all","count":5}'
```

---

## 🧪 How to Test Everything

### Via curl

```bash
# Health
curl http://localhost:8000/api/health

# Models
curl http://localhost:8000/api/models

# Chat (streaming)
curl -N -X POST http://localhost:8000/api/chat \
  -H "Content-Type: application/json" \
  -d '{"messages":[{"role":"user","content":"Say hi in 2 words"}]}'

# All tests
curl -X POST http://localhost:8000/api/test \
  -H "Content-Type: application/json" \
  -d '{"test_type":"all","count":5}'
```

### Via the API client (`server/api.py`)

```bash
cd /home/user/cfc-v5
python3 server/api.py
```

```python
from server.api import CFCClient
c = CFCClient("http://127.0.0.1:8000")

# Streaming
for chunk in c.stream("hello", model="@cf/moonshotai/kimi-k2.5"):
    print(chunk, end="", flush=True)

# Tests
print(c.test("all", 5))
```

### Via the CLI console (`extra/console.py`)

```bash
python3 extra/console.py
cfc> connect http://127.0.0.1:8000
cfc> ask what is the capital of France?
cfc> models
cfc> status
cfc> quit
```

---

## ⚙️ Environment Variables

| Var | Default | Purpose |
|-----|---------|---------|
| `CFC_HOST` | `0.0.0.0` | Server bind address |
| `CFC_PORT` | `8000` | Server port |
| `CFC_MODEL` | `@cf/moonshotai/kimi-k2.5` | Default model |
| `CFC_SYS` | concise helper | Default system prompt |
| `CFC_BURST` | `15` | Providers spawned per batch |
| `CFC_MAXP` | `999999` | Max providers (unlimited) |
| `CFC_RETRY` | `3` | Auto-retries on error |
| `CFC_MOCK` | `0` | Use offline mock (`1`) |
| `CFC_WS` | real URL | Override WebSocket base |

---

## 🛡️ Error Handling (`server/exception.py`)

The server classifies every exception so the pipeline knows whether
to retry, escalate, or fail:

| Type | Pattern | Behavior |
|------|---------|----------|
| `reset` | "Connection reset by peer", "Broken pipe", "Connection refused" | Retry on fresh provider |
| `blocked` | "Blocked for:", "code interpreter abuse", "content filter" | Retry on fresh provider |
| `timeout` | "timeout", "no response" | Retry on fresh provider |
| `unknown` | anything else | Fail with error message |

Every endpoint is wrapped by a **global exception handler** so an
unhandled error returns `{"error": "..."}` (HTTP 500) instead of
crashing the server.

---

## ♾️ Scaling & Concurrency

- **Each user request = one provider** from the pool (one WebSocket).
- **First users**: pool is empty → batch spawn 15 providers in parallel (~2s).
- **Subsequent users**: providers are hot → **0ms acquire**.
- **Under heavy load**: pool grows automatically (up to 999999).
- **No queue**: every request triggers its own provider spawn when needed.
- **Auto-heal**: dead providers are discarded and replaced.
- **Stateless**: no session memory; server stays light after bursts.

---

## 📋 Troubleshooting

| Problem | Fix |
|---------|-----|
| "Connection reset by peer" | Auto-retry handles it (up to 3 tries) |
| "Blocked for: ..." | Auto-retry with fresh provider |
| Server won't start | Check port: `fuser -k 8000/tcp` |
| UI blank | Verify `ui/index.html` exists; hard refresh (Ctrl+Shift+R) |
| Models empty | Run in live mode from an unblocked IP, or use mock |
| Mock connection refused | Start mock first: `python3 mock.py &` |
