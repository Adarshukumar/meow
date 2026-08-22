import asyncio, logging, os
from provider import CloudflareProvider
log = logging.getLogger("cfc")
DMODEL = os.getenv("CFC_MODEL", "@cf/moonshotai/kimi-k2.5")
DSYS = os.getenv("CFC_SYS", "You are helpful.")
BURST = int(os.getenv("CFC_BURST", "15"))
MAXP = int(os.getenv("CFC_MAXP", "300"))
class Pool:
    def __init__(self):
        self.q = asyncio.Queue()
        self.c = 0; self.r = 0; self.a = 0; self.f = 0
    async def acquire(self):
        if not self.q.empty():
            p = self.q.get_nowait(); self.a += 1; return p
        remaining = MAXP - (self.c - self.r)
        if remaining > 0:
            b = min(BURST, remaining)
            log.info(f"spawning {b}")
            rs = await asyncio.gather(*[self._boot() for _ in range(b)], return_exceptions=True)
            good = [r for r in rs if isinstance(r, CloudflareProvider)]
            for p in good[1:]: await self.q.put(p)
            if good: self.a += 1; return good[0]
            raise RuntimeError("all failed")
        p = await self.q.get(); self.a += 1; return p
    async def _boot(self):
        p = await asyncio.get_event_loop().run_in_executor(
            None, lambda: CloudflareProvider(model=DMODEL, system=DSYS, max_tokens=512))
        self.c += 1; return p
    async def release(self, p):
        self.a -= 1; self.r += 1
        if not p._on: p.close(); self.f += 1; return
        await self.q.put(p)
    @property
    def stats(self):
        return {"hot": self.q.qsize(), "active": self.a,
                "created": self.c, "released": self.r, "failures": self.f}
