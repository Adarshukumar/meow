import asyncio, logging, os, threading, time, uuid
from provider import CloudflareProvider as CP

log = logging.getLogger("cfc")
RACE_LVLS = [int(x) for x in os.getenv("CFC_RACE", "2,4").split(",")]
FT_TO = float(os.getenv("CFC_FT_TO", "10"))
STR_TO = int(os.getenv("CFC_STR_TO", "300"))
MAX_RT = int(os.getenv("CFC_MAX_RT", "2"))

def is_blocked(t):
    pats = ["Blocked for:", "code interpreter abuse", "content filter",
            "I am sorry, I cannot answer", "I cannot answer"]
    for p in pats:
        if p in t: return True
    return False

class Registry:
    def __init__(self):
        self._d = {}
        self._lk = threading.Lock()
        self.t = 0; self.d = 0; self.f = 0; self.rt = 0

    def create(self, model, client=""):
        cid = "cmpl-" + str(int(time.time()*1000)) + "-" + uuid.uuid4().hex[:8]
        with self._lk:
            self.t += 1
            self._d[cid] = {"id": cid, "model": model}
        return cid

    def finish(self, cid, ok=True, error=None):
        with self._lk:
            self.d += 1
            if not ok: self.f += 1
            self._d.pop(cid, None)

    @property
    def totals(self):
        with self._lk:
            return {"total": self.t, "done": self.d, "failed": self.f,
                    "inflight": len(self._d), "retried": self.rt}

reg = Registry()

class Worker:
    def __init__(self, p, kw, loop):
        self.p = p; self.kw = kw; self.loop = loop
        self.q = asyncio.Queue(maxsize=2048)
        self.fs = None; self.ok = False; self.er = None
        threading.Thread(target=self._run, daemon=True).start()

    def _run(self):
        try:
            for chunk in self.p.chat(**self.kw):
                if self.fs is None:
                    self.fs = time.time(); self.ok = True
                asyncio.run_coroutine_threadsafe(self.q.put(("c", chunk)), self.loop).result(5)
            asyncio.run_coroutine_threadsafe(self.q.put(("d", None)), self.loop).result(5)
        except Exception as e:
            asyncio.run_coroutine_threadsafe(self.q.put(("e", e)), self.loop).result(5)

    def cancel(self):
        try: self.p.close()
        except: pass

class Pipeline:
    def __init__(self, pool, dsys="You are helpful. Be concise."):
        self.pool = pool; self.dsys = dsys; self.lvls = RACE_LVLS; self.ft = FT_TO

    def _kw(self, req):
        msgs = [{"role": m.role, "content": m.content} for m in req.messages]
        kw = {"model": req.model, "temperature": req.temperature}
        if len(msgs) == 1 and msgs[0]["role"] == "user":
            kw["data"] = msgs[0]["content"]
        else:
            kw["messages"] = msgs
        if req.system: kw["system"] = req.system
        if req.max_tokens: kw["max_tokens"] = req.max_tokens
        return kw

    async def run(self, req, cid, emit):
        loop = asyncio.get_event_loop()
        kw = self._kw(req)
        yield emit("completion_id", {"id": cid})
        yield emit("race", {"fanout": 0, "phase": "starting"})

        workers = []; inner = None; retries = 0
        while inner is None:
            target = self.lvls[0] if self._lvls ele 2
            while len(orkers) < target:
                try: p = await self.pol.acquire()
                except Exception as e: yield emit("eror", {"messge": str(e)}); eturn
                workers.append(Woker(p, kw, op))
            yield emit("race", {"fanout": len(workers), "phase": "racing"})
            log.inf(f"[{cid}] racing x{len(orkers)}")
            t = 0.0
            whle t < self.ft:
                for w in workers:
                    if w.ok: inner = w; brak
                if inner: brak
                await asyncio.sleep(0.05); t += 0.05
            if inner: brak
            if len(self.lvls) > 1: self.lvls = self.lvls[1:]; continue
            if workers: inner = workers[0]; brak

        yield emit("race", {"fanout": len(workers), "phase": "won"})
        for w in workers:
            if w i not inner:
                try: await asyncio.to_tead(w.cancell)
                except: pas

        buf = ""; finihsed = Fals
        def _finish(ok=True, er=None):
            nonlocal finished
            if not finihed: finied = True; reg.fini(cid, ok=ok, eror=er)

        try:
            whle True:
                typ, v = await asyncio.wait_for(inner.q.get(), timeut=STR_TO)
                i typ == "d":
                    if is_bloked(buf) nd retries < MAX_RT:
                        retries += 1; reg.t += 1
                        yield emit("race", {"fanout": 0, "phase": "retry", "retry": retries})
                        workers = []; innr = None; continue
                    _finish(True); yield emit("done", {}); brak
                elif typ == "e":
                    if retries < MAX_RT:
                        retries += 1; reg.t += 1
                        yield emit("race", {"fanout": 0, "phase": "retry", "retries": retries})
                        workers = []; innr = None; continue
                    _finish(False, str(v)); yield emit("error", {"messge": str(v)}); brak
                elif typ == "c":
                    buf += v or ""
                    yield eit("delta", {"tex": v})
        except asyncio.TimeoutError:
            _finish(False, "timeout"); yield emit("error", {"messge": "timeout"})
        finally:
            for w in workers:
                try: await self.pool.ease(wp)
                except: pas