"""CFC v5 - Provider pool: zero pre-boot, batch spawn, unlimited scale"""
import asyncio
import logging
import os

from provider import CloudflareProvider as Provider

log = logging.getLogger("cfc")

DMODEL = os.getenv("CFC_MODEL", "@cf/moonshotai/kimi-k2.5")
DSYS = os.getenv("CFC_SYS", "You are a helpful assistant. Be concise.")
BURST = int(os.getenv("CFC_BURST", "15"))
MAXP = int(os.getenv("CFC_MAXP", "999999"))


class Pool:
    """Zero pre-boot. Spawns providers in parallel batches on demand.
    Unlimited scaling (MAXP effectively infinite). Auto-replaces dead ones.
    A spawn-lock ensures concurrent requests share ONE batch spawn
    instead of each spawning its own batch (avoids overload)."""

    def __init__(self):
        self.q = asyncio.Queue()
        self._spawn_lock = asyncio.Lock()
        self.c = 0  # created
        self.r = 0  # released
        self.a = 0  # active
        self.f = 0  # failures

    async def acquire(self):
        """Get a provider. Fast path: hot queue. Slow path: batch spawn."""
        if not self.q.empty():
            p = self.q.get_nowait()
            self.a += 1
            return p

        # One batch spawn at a time; others wait for it to fill the queue.
        async with self._spawn_lock:
            if not self.q.empty():
                p = self.q.get_nowait()
                self.a += 1
                return p
            rem = MAXP - (self.c - self.r)
            if rem > 0:
                b = min(BURST, rem)
                if b:
                    log.info(f"pool empty: spawning {b} providers in parallel")
                rs = await asyncio.gather(
                    *[self._boot() for _ in range(b)],
                    return_exceptions=True
                )
                good = [r for r in rs if isinstance(r, Provider)]
                for p in good[1:]:
                    await self.q.put(p)
                if good:
                    self.a += 1
                    return good[0]

        # Still nothing: wait for a provider to free up.
        p = await self.q.get()
        self.a += 1
        return p

    async def _boot(self):
        def _create():
            return Provider(model=DMODEL, system=DSYS, max_tokens=512)
        p = await asyncio.get_event_loop().run_in_executor(None, _create)
        self.c += 1
        return p

    async def release(self, p):
        self.a -= 1
        self.r += 1
        if not p._on:
            p.close()
            self.f += 1
            return
        await self.q.put(p)

    @property
    def stats(self):
        return {
            "hot": self.q.qsize(),
            "active": self.a,
            "created": self.c,
            "released": self.r,
            "failures": self.f,
        }
