"""
flowsite.py — local mock of the perchance image-generation API contract.

Reproduces the token chain observed in a real Chrome HAR so the flow engine can
be verified offline:

  GET  /api/getAccessCodeForAdPoweredStuff  -> plain-text 64-hex adAccessCode
  GET  /api/verifyUser?thread=0             -> {"status":"already_verified","userKey":...}
  POST /api/generate?userKey&requestId&adAccessCode -> {"status":"queued","imageId":...}
  GET  /api/getUserQueuePosition?userKey&requestId  -> position counts down, then imageToken
  GET  /api/downloadTemporaryImage?t=<token>        -> PNG bytes

Tokens are validated: a generate call with a missing/wrong token is rejected 403,
so the test proves propagation actually happened.
"""

import asyncio
import secrets

from aiohttp import web

PNG = bytes.fromhex(
    "89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c489"
    "0000000a49444154789c63000100000500010d0a2db40000000049454e44ae426082"
)

STATE = {"ad_code": None, "user_key": None, "issued": {}, "queue": {}}


async def access_code(request):
    STATE["ad_code"] = secrets.token_hex(32)
    return web.Response(text=STATE["ad_code"], content_type="text/html")


async def verify_user(request):
    STATE["user_key"] = secrets.token_hex(32)
    return web.json_response({"status": "already_verified", "userKey": STATE["user_key"]})


async def generate(request):
    q = request.query
    if q.get("adAccessCode") != STATE["ad_code"]:
        return web.json_response({"error": "bad adAccessCode"}, status=403)
    if q.get("userKey") != STATE["user_key"]:
        return web.json_response({"error": "bad userKey"}, status=403)
    raw = await request.read()
    try:
        import json
        payload = json.loads(raw or b"{}")
    except Exception:
        return web.json_response({"error": "body must be JSON"}, status=400)
    if not payload.get("prompt"):
        return web.json_response({"error": "prompt required"}, status=400)
    if payload.get("userKey") != STATE["user_key"]:
        return web.json_response({"error": "body userKey mismatch"}, status=403)

    rid = q.get("requestId", "")
    token = "v1." + secrets.token_urlsafe(48)
    STATE["queue"][rid] = {"left": 3, "token": token, "prompt": payload["prompt"]}
    return web.json_response({"status": "queued", "requestId": rid})


async def queue_position(request):
    q = request.query
    if q.get("userKey") != STATE["user_key"]:
        return web.json_response({"error": "bad userKey"}, status=403)
    rid = q.get("requestId", "")
    job = STATE["queue"].get(rid)
    if not job:
        return web.json_response({"status": "unknown"}, status=404)
    if job["left"] > 0:
        job["left"] -= 1
        return web.json_response({"status": "queued", "position": job["left"]})
    return web.json_response({
        "status": "completed", "position": 0,
        "imageToken": job["token"], "prompt": job["prompt"],
    })


async def download(request):
    t = request.query.get("t", "")
    known = {j["token"] for j in STATE["queue"].values()}
    if t not in known:
        return web.json_response({"error": "bad token"}, status=403)
    return web.Response(body=PNG, content_type="image/png")


app = web.Application()
app.router.add_get("/api/getAccessCodeForAdPoweredStuff", access_code)
app.router.add_get("/api/verifyUser", verify_user)
app.router.add_post("/api/generate", generate)
app.router.add_get("/api/getUserQueuePosition", queue_position)
app.router.add_get("/api/downloadTemporaryImage", download)

if __name__ == "__main__":
    web.run_app(app, host="127.0.0.1", port=8901, print=None)
