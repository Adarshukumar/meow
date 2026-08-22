#!/usr/bin/env python3
"""V5 Mock"""
import asyncio, json, os, re, time, uuid
import uvicorn
from fastapi import FastAPI, WebSocket, WebSocketDisconnect

H,P = "127.0.0.1", int(os.getenv("MOCK_PORT", "8799"))
app = FastAPI(title="mock")

MODELS = [
    {"name":"@cf/zai-org/glm-4.7-flash","task":{"name":"Text Generation"},"properties":[{"property_id":"context_window","value":"131072"}]},
    {"name":"@cf/moonshotai/kimi-k2.5","task":{"name":"Text Generation"},"properties":[{"property_id":"context_window","value":"262144"}]},
]
REPLIES = [
    ("Friendly reply.", "Hello! CFC v5 mock is ready."),
    ("Code example.", "```python\nprint('v5 works!')\n```"),
    ("Architecture.", "CFC v5 = pool + race x2 + retry."),
]

@app.websocket("/agents/playground/{sid}")
async def pg(ws: WebSocket, sid: str):
    await ws.accept()
    await ws.send_text(json.dumps({"type":"cf_agent_identity","id":str(uuid.uuid4()),"identity":{"name":"mock"}}))
    await ws.send_text(json.dumps({"type":"cf_agent_state","id":str(uuid.uuid4()),"state":{"connected":True}}))
    await ws.send_text(json.dumps({"type":"cf_agent_mcp_servers","id":str(uuid.uuid4()),"servers":[]}))
    try:
        while True:
            r = await ws.receive_text()
            try: m = json.loads(r)
            except: continue
            t = m.get("type","")
            if t=="cf_agent_stream_resume_request":
                await ws.send_text(json.dumps({"type":"cf_agent_stream_resume_none","id":str(uuid.uuid4())}))
            elif t=="rpc":
                await ws.send_text(json.dumps({"type":"rpc","id":m.get("id"),"done":True,"success":True,"result":MODELS}))
            elif t=="cf_agent_state":
                await ws.send_text(json.dumps({"type":"cf_agent_state","id":str(uuid.uuid4()),"state":m.get("state",{})}))
            elif t=="cf_agent_use_chat_request":
                rid = m.get("id") or str(uuid.uuid4())
                dl = 0
                try:
                    body = json.loads(m.get("init",{}).get("body","{}"))
                    for mm in body.get("messages",[]):
                        if mm.get("role")=="user":
                            for pp in mm.get("parts",[]):
                                if pp.get("type")=="text":
                                    mtch = re.search(r"\[delay:([\d.]+)\]", pp.get("text",""))
                                    if mtch: dl = float(mtch.group(1))
                except: pass
                if dl>0: await asyncio.sleep(dl)
                idx = int(time.time()) % len(REPLIES)
                reason, text = REPLIES[idx]
                def frm(inner, done=False):
                    return json.dumps({"type":"cf_agent_use_chat_response","id":rid,
                                       "body":json.dumps(inner,ensure_ascii=False),"done":done},ensure_ascii=False)
                await ws.send_text(frm({"type":"reasoning-start"}))
                for tok in [reason[i:i+5] for i in range(0,len(reason),5)]:
                    await ws.send_text(frm({"type":"reasoning-delta","delta":tok}))
                    await asyncio.sleep(0.01)
                await ws.send_text(frm({"type":"reasoning-end"}))
                for tok in [text[i:i+5] for i in range(0,len(text),5)]:
                    await ws.send_text(frm({"type":"text-delta","delta":tok}))
                    await asyncio.sleep(0.01)
                await ws.send_text(frm({"type":"text-end"},done=True))
            elif t=="cf_agent_chat_clear":
                await ws.send_text(json.dumps({"type":"cf_agent_chat_clear","id":str(uuid.uuid4())}))
    except WebSocketDisconnect: pass
    except Exception as e: print(f"[mock] {e}")
    finally:
        try: await ws.close()
        except: pass

if __name__=="__main__":
    print(f"[mock] v5 on ws://{H}:{P}")
    uvicorn.run(app,host="0.0.0.0",port=P,log_level="warning")
