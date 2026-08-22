#!/usr/bin/env python3
"""CFC v5 - Advanced CLI console for interactive use"""
import cmd
import json
import os
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "server"))


class CFCConsole(cmd.Cmd):
    intro = """
  ____ ____ ____
 / ___/ ___/ ___|   CFC v5 Advanced Console
| |   | |   | |
| |___| |___| |___
 \\____|____|____|   Type 'help' for commands
    """
    prompt = "cfc> "

    def __init__(self):
        super().__init__()
        self.client = None
        self.connected = False
        self.history = []

    def do_connect(self, arg):
        """Connect to server. Usage: connect [base_url]"""
        base = arg or "http://127.0.0.1:8000"
        try:
            from api import CFCClient
            self.client = CFCClient(base)
            h = self.client.health()
            self.connected = True
            print(f"Connected to {base}")
            print(f"  status: {h.get('status')} | mode: {h.get('mode')}")
            print(f"  pool: {h.get('pool', {})}")
        except Exception as e:
            print(f"Connection failed: {e}")

    def do_disconnect(self, arg):
        """Disconnect from server"""
        self.client = None
        self.connected = False
        print("Disconnected.")

    def do_ask(self, arg):
        """Ask a question. Usage: ask <question>"""
        if not self.connected:
            print("Not connected. Use 'connect' first.")
            return
        if not arg:
            print("Usage: ask <question>")
            return
        try:
            t0 = time.time()
            text = ""
            for chunk in self.client.stream(arg):
                print(chunk, end="", flush=True)
                text += chunk
            print()
            self.history.append((arg, text))
            print(f"\n(took {time.time()-t0:.1f}s, {len(text)} chars)")
        except Exception as e:
            print(f"Error: {e}")

    def do_models(self, arg):
        """List available models"""
        if not self.connected:
            print("Not connected.")
            return
        try:
            models = self.client.models()
            print(f"\nAvailable Models ({len(models)}):")
            for m in models[:25]:
                print(f"  {m['short']} ({m.get('context', '?')}k)")
            if len(models) > 25:
                print(f"  ... and {len(models)-25} more")
        except Exception as e:
            print(f"Error: {e}")

    def do_test(self, arg):
        """Run server tests. Usage: test [all|health|chat|burst|recovery]"""
        if not self.connected:
            print("Not connected.")
            return
        ttype = arg or "all"
        try:
            res = self.client.test(ttype, 3)
            for r in res.get("results", []):
                status = "PASS" if r.get("status") == "ok" else "FAIL"
                print(f"  [{status}] {r.get('test')}: {json.dumps({k: v for k, v in r.items() if k != 'test'})[:80]}")
        except Exception as e:
            print(f"Error: {e}")

    def do_status(self, arg):
        """Show server status"""
        if not self.connected:
            print("Not connected.")
            return
        try:
            h = self.client.health()
            print(f"Server: {h.get('status')} | Mode: {h.get('mode')}")
            print(f"Pool: {h.get('pool', {})}")
            print(f"Requests: {h.get('requests', {})}")
        except Exception as e:
            print(f"Error: {e}")

    def do_history(self, arg):
        """Show conversation history"""
        if not self.history:
            print("No history.")
            return
        for i, (q, a) in enumerate(self.history[-10:], 1):
            print(f"[{i}] Q: {q[:60]}...")
            print(f"    A: {a[:80]}...")
            print()

    def do_shell(self, arg):
        """Execute shell command"""
        if arg:
            os.system(arg)

    def do_quit(self, arg):
        """Exit the console"""
        print("Goodbye!")
        return True

    def do_exit(self, arg):
        return self.do_quit(arg)


if __name__ == "__main__":
    CFCConsole().cmdloop()
