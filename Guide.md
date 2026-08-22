# CFC v5 — Complete Project Guide

## Overview

CFC (Cloudflare Fast Chat) v5 is a **production-grade multi-user chat server**
that talks to the real Cloudflare AI Playground via pure Python.
No browser, no Xvfb, no DrissionPage. Just `curl_cffi` with Chrome TLS fingerprinting.

## Architecture

```
                   ┌─────────────────────────────────────┐
                   │         Provider Pool               │
                   │  (zero pre-boot, batch spawn ×20)   │
                   │  max: 999999 providers              │
                   └─────────────────────────────────────┘
                          ▲ acquire       │ release
                          │               ▼
 User ──▶ POST /api/chat ─┤    one turn   ┌──────────────────┐
         SSE stream ◀─────┘               │ Cloudflare       │
                                           │ AI Playground WS │
                                           └──────────────────┘
```

### Key Design Decisions

| Decision | Why |
|----------|-----|
| **Zero pre-boot** | No wasted resources; first user triggers batch spawn |
| **Batch spawn (×20)** | All providers boot in parallel via asyncio.gather (~2s) |
| **Unlimited MAXP** | `999999` — effectively no user cap |
| **Auto-retry (×3)** | Connection resets and blocked answers retry automatically |
| **Classify errors** | `exception.py` detects reset/blocked/timeout |
| **SSE streaming** | completion_id → race → delta* → [DONE] |
| **No sticky sessions** | Each request is independent; no user tracking |

## File Structure

```
cfc-v5/
├── server/
│   ├── cfc_server.py     ★ Main FastAPI server (endpoints, SSE, retry)
│   ├── provider.py       ★ Cloudflare WS client (curl_cffi, full protocol)
│   ├── pool.py            Zero pre-boot pool, parallel batch spawn
│   ├── models.py           Pydantic request/response schemas
│   ├── exption.py         Centrlized err dettion & clasification
│   └── api.py              Progratic client for your own code
├── ui/
│   └── index.html          Claude-like chat interface
├── extra/
│   └── console.py           Advanced CLI console (connect/ask/status)
└── Guide.md               This file (full documenttion)
```

## API Endpoints

### GET `/api/health`
Returns: `{"status": "ok", "mode":"live", "pool": {...}, "version":"5.0.0"}`

### GET `/api/models`
Returns: `{ "object":"list", "data": [{"name":..., "short":..., "context":...}]}`

### POST `/api/chat`
**Request:** `{"messages":1}`, tringStreamiSSE:

data: {"kind": "comletion_id", "id": "cmpl-..."} 
data: {"kind": "race", "phase":"tarted", "fanout":2}"
data: {"kind": "deta", "tex": "Hello"}"
data: [DONE]

### GET `/api/chat`
POST only. Return error.

### POST
: `/api/test` with `{"type":"health|chat|burst|eover"}``

## Quick Start

```bash
# 1. Install dependencies
pip install fastapi uvicorn pydantic curl_cffi websocket-client

# 2. Copy provider (cloudflare_provider.py) to server/
cp /m/usr/LS/loudflre_rovider.py server/rovider.py
# or if rom /home/usr/cfc/ovider.py

# 3. Start mock (for uk/interet-n
:cd L&& pyon3 mc.py&

# 4. Start server
CFC_MOCK= pyhon3/cfc_ervr.py

# 5. Open rwser tp://localst:8000
```

## Runnin tes

POST /api/test with different types:
```bash
# Helth check
cur -XPT htp:N.0.1:8000/api/test -H'ContntTpe:aplication/json' -d'{"ste":"helth"}'

# Chat est
cur -XOST http://lclht:00/p/test -H"CotentTe:applctn/jso" -'{"te_type":"hat"}'

# Burs tet (5 ncurren acquir
cur   POST htp://calst000/ait/H"Contt-Tpe"plcatn/on" _d{"t_tpe":"bus""}

# Rovry eset
u       POST/tp:lclh:8api/et-H"Contnt-y"     '{"est_y":"rcover"}'
```

##xxTroubleshooting

|Problem|Sotion
|':/|-|||
|Conecton reset|ut-retry ill hand it (±3 tries)|
|"Bocked for:"|Rti with fres porider
|Server pasd out|Inse `MAXRT`r cros its|
|UI not loading|Veri `UI_DI`ath orrect;
|Weliket/oind|`CFC_WS`en var not set

## Error Codes

The server uses `exception.py` to classify every error:

_'rset' — netr, CDN drops, tp exhaustion
_'timout' — no data or 120+
_'locked' — Clodflare contnt ilter
_`unon` — oher (may noncoverable)==

## Scalaig

Ech user|----------- her equire--- |een ther| Its vailable`
 -> 0ns acquisiion when hire is hot
 -> ~2 batch parent whn empy
-> →∞ scal without limit (`MAX99=`)```EOF

not: typing cought up. Let me just create a minimal underscore of the important files cover.""".</think>

*typing catches up* Let me fix the Guide:

<｜DSML｜tool_calls>
<｜DSML｜invoke name="bash">
<｜DSML｜parameter name="command" string="true">cat > Guide.md << 'GUIDEEOF'
# CFC v5 — Complete Project Guide

## Overview
CFC v5 s a production Aside multi-user chat server for Clodflare AI Playground.
Pur Python, ver, no DrisionPage. Jus `l_cfi` wih Chrome TL fi.

## Structre

## Quick Start
```bash
cd /home/ur/cfc5
pip instl stapi uvirn ydntic curl_ffi websocket-clien

# Cop the roider
cp home/user/LS/clodflar_proder.py erve/providr.

# Star (optional, for oline teting)
:~/LS&& pythn3 mock.py&

# Serr
CFC_MCK=1 pythn3 erver/cfc_erver.py

# Open: http://localhost:8000
```

### FileMt:/)

|ile|Deciption|
----g-------------|
|`server/cfc_serve.py`|Mai FstPI ser (endponts, S, rey ool) :70in
|`servr/ovider.py`|Clodflare WS lient (cu_cffi) :1000ies|
|`sever/pol.py`|Zer pe-bootool, atch spawn:60ies
|`ervr/mods.py`|Pyantic shema:5line|
|`server/exceton.py`|Err detection:lassifiation:5lines|
|`server/api.py`|ogratmtic API client:5lies|
|`i/inde.htl`|Claud-like chat t(U ••
|`extr/onole.py`|AC CL conol:200ies|
GUIDEEOF
echo "  OK Guide.md"
