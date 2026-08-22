"""CFC v5 - Programmatic API client for use from any Python code"""
import json
import urllib.request
from typing import Iterator


class CFCError(Exception):
    pass


class CFCClient:
    def __init__(self, base_url="http://127.0.0.1:8000", timeout=300):
        self.base = base_url.rstrip("/")
        self.timeout = timeout

    # ── info ─────────────────────────────────────────
    def health(self) -> dict:
        return self._get("/api/health")

    def models(self) -> list:
        return self._get("/api/models").get("data", [])

    def test(self, test_type="all", count=5) -> dict:
        body = json.dumps({"test_type": test_type, "count": count}).encode()
        req = urllib.request.Request(
            f"{self.base}/api/test", data=body,
            headers={"Content-Type": "application/json"},
        )
        with urllib.request.urlopen(req, timeout=120) as r:
            return json.loads(r.read())

    # ── chat ─────────────────────────────────────────
    def chat(self, messages, model=None, temperature=0.7,
             system=None, max_tokens=None) -> str:
        return "".join(self.stream(messages, model, temperature,
                                   system, max_tokens))

    def stream(self, messages, model=None, temperature=0.7,
               system=None, max_tokens=None, client_id=None) -> Iterator[str]:
        if isinstance(messages, str):
            messages = [{"role": "user", "content": messages}]
        payload = {
            "messages": messages,
            "model": model or "@cf/moonshotai/kimi-k2.5",
            "temperature": temperature,
            "stream": True,
        }
        if system:
            payload["system"] = system
        if max_tokens:
            payload["max_tokens"] = max_tokens
        if client_id:
            payload["client_id"] = client_id

        body = json.dumps(payload).encode()
        req = urllib.request.Request(
            f"{self.base}/api/chat", data=body,
            headers={"Content-Type": "application/json"},
        )
        try:
            resp = urllib.request.urlopen(req, timeout=self.timeout)
        except urllib.error.HTTPError as e:
            detail = e.read().decode("utf-8", "replace")[:200]
            raise CFCError(f"HTTP {e.code}: {detail}")
        except Exception as e:
            raise CFCError(str(e))
        with resp:
            for raw in resp:
                line = raw.decode("utf-8", "replace").strip()
                if not line.startswith("data:"):
                    continue
                d = line[5:]
                if d == "[DONE]":
                    break
                try:
                    ev = json.loads(d)
                except Exception:
                    continue
                if ev.get("kind") == "error":
                    raise CFCError(ev.get("message", ""))
                if ev.get("kind") == "delta":
                    yield ev.get("text", "")

    def _get(self, path):
        try:
            with urllib.request.urlopen(f"{self.base}{path}", timeout=15) as r:
                return json.loads(r.read())
        except Exception as e:
            raise CFCError(f"GET {path}: {e}")


if __name__ == "__main__":
    c = CFCClient()
    print("health:", c.health()["status"])
    print("models:", len(c.models()))
    print("--- test all ---")
    print(json.dumps(c.test("all", 3), indent=2)[:500])
    print("--- stream ---")
    for chunk in c.stream("Say hi in 2 words"):
        print(chunk, end="", flush=True)
    print()
