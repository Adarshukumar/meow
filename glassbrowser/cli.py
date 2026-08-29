"""
cli.py — command line entry point for GlassBrowser.

    python -m glassbrowser https://example.com
    python -m glassbrowser https://example.com --out capture.json --depth 1
    python -m glassbrowser https://site.test --submit-form 0 --data user=me
    python -m glassbrowser https://site.test --xhr POST /api/login --data '{"a":1}'
    python -m glassbrowser https://site.test --ws 5
"""

from __future__ import annotations

import argparse
import asyncio
import json
import os
import sys
import time
from datetime import datetime

from .browser import GlassBrowser
from .recorder import Recorder


def _kv(pair: str) -> tuple[str, str]:
    if ":" not in pair:
        raise argparse.ArgumentTypeError(f"expected Name:Value, got {pair!r}")
    k, v = pair.split(":", 1)
    return k.strip(), v.strip()


def _field(pair: str) -> tuple[str, str]:
    if "=" not in pair:
        raise argparse.ArgumentTypeError(f"expected key=value, got {pair!r}")
    k, v = pair.split("=", 1)
    return k.strip(), v


def _data_arg(raw: str):
    """--data accepts form pairs (a=b&c=d), JSON, or a raw string."""
    raw = raw.strip()
    if raw.startswith("{") or raw.startswith("["):
        try:
            return json.loads(raw)
        except json.JSONDecodeError:
            pass
    if "=" in raw and not raw.startswith("{"):
        out = {}
        for chunk in raw.split("&"):
            if "=" in chunk:
                k, v = chunk.split("=", 1)
                out[k.strip()] = v.strip()
        if out:
            return out
    return raw


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        prog="glassbrowser",
        description="Headless browser + full network capture, built on curl_cffi.",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=(
            "examples:\n"
            "  python -m glassbrowser https://example.com\n"
            "  python -m glassbrowser https://example.com -o cap.json --depth 1 --robots\n"
            "  python -m glassbrowser https://site.test --submit-form 0 --data user=me&pass=x\n"
            "  python -m glassbrowser https://site.test --xhr POST /api/v1/login --data '{\"u\":\"a\"}'\n"
            "  python -m glassbrowser https://site.test --ws 5\n"
        ),
    )
    p.add_argument("urls", nargs="+", help="one or more URLs to load")

    g = p.add_argument_group("capture")
    g.add_argument("-o", "--out", default=None, help="JSON capture path (default: captures/<host>-<ts>.json)")
    g.add_argument("--body-limit", type=int, default=256 * 1024, help="max stored body chars (default 262144)")
    g.add_argument("--no-bodies", action="store_true", help="store metadata only, no bodies")
    g.add_argument("--binary-bodies", action="store_true", help="store binary bodies base64-encoded")
    g.add_argument("--no-waterfall", action="store_true", help="skip the console waterfall")

    g = p.add_argument_group("browser behaviour")
    g.add_argument("--impersonate", default="chrome", help="browser fingerprint target (default: chrome)")
    g.add_argument("--timeout", type=float, default=30.0)
    g.add_argument("--max-redirects", type=int, default=15)
    g.add_argument("--max-resources", type=int, default=150)
    g.add_argument("--concurrency", type=int, default=12)
    g.add_argument("--depth", type=int, default=1, help="iframe recursion depth (default 1)")
    g.add_argument("--same-origin", action="store_true", help="only fetch same-origin sub-resources")
    g.add_argument("--no-favicon", action="store_true", help="do not auto-request /favicon.ico")
    g.add_argument("--robots", action="store_true", help="also request /robots.txt")
    g.add_argument("--proxy", default=None, help="proxy for http/https/ws/wss")
    g.add_argument("--insecure", action="store_true", help="skip TLS verification")
    g.add_argument("-H", "--header", action="append", type=_kv, default=[], metavar="Name:Value")

    g = p.add_argument_group("actions")
    g.add_argument("--submit-form", type=int, default=None, metavar="INDEX", help="submit a discovered form")
    g.add_argument("--xhr", nargs=2, action="append", default=[], metavar=("METHOD", "URL"),
                   help="fire an arbitrary request, e.g. --xhr POST /api/login")
    g.add_argument("--data", action="append", default=[], metavar="PAYLOAD",
                   help="form payload for --submit-form/--xhr (a=b&c=d)")
    g.add_argument("--json", action="append", default=[], metavar="JSON",
                   help="JSON body for --xhr (sent as application/json)")
    g.add_argument("--ws", type=float, default=None, metavar="SECONDS",
                   help="connect to discovered WebSocket URLs and capture frames")
    g.add_argument("--ws-url", default=None, help="explicit WebSocket URL to capture")
    g.add_argument("--ws-send", action="append", default=[], help="message to send on the WebSocket")

    g = p.add_argument_group("output")
    g.add_argument("-q", "--quiet", action="store_true", help="suppress the live console stream")
    g.add_argument("--no-color", action="store_true")
    g.add_argument("--show-body", action="store_true", help="print the main document body")
    return p


async def run(args: argparse.Namespace) -> int:
    rec = Recorder(
        echo=not args.quiet,
        color=False if args.no_color else None,
        body_limit=args.body_limit,
        store_bodies=not args.no_bodies,
        binary_bodies=args.binary_bodies,
    )

    data_payloads = [_data_arg(d) for d in args.data]
    payload = data_payloads[0] if data_payloads else None
    json_payloads = []
    for j in args.json:
        try:
            json_payloads.append(json.loads(j))
        except json.JSONDecodeError as e:
            print(f"invalid --json: {e}", file=sys.stderr)
            return 2
    json_payload = json_payloads[0] if json_payloads else None
    pages: dict = {}

    exit_code = 0
    for url in args.urls:
        browser = GlassBrowser(
            impersonate=args.impersonate,
            timeout=args.timeout,
            verify=not args.insecure,
            max_redirects=args.max_redirects,
            max_resources=args.max_resources,
            concurrency=args.concurrency,
            depth=args.depth,
            same_origin=args.same_origin,
            fetch_favicon=not args.no_favicon,
            fetch_robots=args.robots,
            proxy=args.proxy,
            recorder=rec,
            extra_headers=dict(args.header),
        )
        try:
            page = await browser.navigate(url)

            if args.submit_form is not None:
                try:
                    await browser.submit_form(args.submit_form, payload if isinstance(payload, dict) else None)
                except IndexError as e:
                    rec.log("error", str(e))
                    exit_code = 2

            for method, target in args.xhr:
                await browser.xhr(method, target, data=payload, json=json_payload)

            if args.ws is not None or args.ws_url:
                seconds = args.ws if args.ws is not None else 5.0
                targets = [args.ws_url] if args.ws_url else [
                    w["url"] for w in page.get("websockets", [])
                ]
                if not targets:
                    rec.log("warn", "no WebSocket URLs discovered — nothing to capture")
                for t in targets[:5]:
                    await browser.capture_websocket(t, seconds=seconds, send=args.ws_send)

            page = browser.page
            pages[url] = page
        finally:
            await browser.close()

        if args.show_body:
            for tx in rec.transactions:
                if tx.kind == "document" and tx.resp_body:
                    rec.header(f"BODY  {tx.url}")
                    print(tx.resp_body[: args.body_limit])
                    break

    # ── report ─────────────────────────────────────────────────────────────
    if not args.quiet and not args.no_waterfall:
        rec.header("WATERFALL")
        bars = rec.waterfall(width=36)
        for b in bars:
            tid = rec.c.dim("#" + str(b["id"]).ljust(3))
            ms = rec.c.dim(str(b["total_ms"]) + "ms")
            rec._print(f"  {tid} {rec.c.cyan(b['bar'])} {ms}")

    extra = {"target": args.urls[0], "impersonate": args.impersonate}
    rec.render_summary(extra)

    if args.out:
        out = args.out
    else:
        host = (args.urls[0].split("//")[-1].split("/")[0]).replace(":", "_") or "capture"
        os.makedirs("captures", exist_ok=True)
        out = os.path.join("captures", f"{host}-{datetime.now():%Y%m%d-%H%M%S}.json")

    path = rec.write_json(out, pages)
    size = os.path.getsize(path)
    rec._print()
    rec._print(f"  {rec.c.bold('capture written')}  {rec.c.green(path)}  {rec.c.dim(f'({size:,} bytes)')}")
    rec._print(f"  {rec.c.dim('transactions')}    {len(rec.transactions)}")
    rec._print()
    return exit_code


# ─────────────────────────────────────────────────────────────────────────────
# subcommands: learn (infer a flow from a HAR) and flow (run one)
# ─────────────────────────────────────────────────────────────────────────────

def cmd_learn(argv) -> int:
    ap = argparse.ArgumentParser(prog="glassbrowser learn",
                                 description="Infer an API flow from a real Chrome HAR file.")
    ap.add_argument("har", help="path to a .har / Chrome network-log JSON export")
    ap.add_argument("-o", "--out", default="flow.json", help="output flow spec (default flow.json)")
    ap.add_argument("--max-steps", type=int, default=24)
    ap.add_argument("--all-paths", action="store_true",
                    help="do not restrict to /api/ paths (noisier)")
    ap.add_argument("--include-trackers", action="store_true",
                    help="keep ad-tech / analytics hosts")
    a = ap.parse_args(argv)

    from .flows import infer_flow_from_file
    spec = infer_flow_from_file(
        a.har, max_steps=a.max_steps,
        api_only=not a.all_paths, include_trackers=a.include_trackers,
    )
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(spec.to_dict(), f, indent=2, ensure_ascii=False)
    print(spec.description)
    print(f"\n  {len(spec.steps)} steps -> {a.out}")
    print(f"  variables to supply: {sorted(k for k, v in spec.vars.items() if not v) or '(none)'}")
    for st in spec.steps:
        poll = f"  [poll {st.poll.interval}s x{st.poll.max}]" if st.poll else ""
        print(f"    {st.method:<6} {st.id}{poll}")
        for k, v in (st.extract or {}).items():
            print(f"           extracts {k} <- {v}")
    return 0


def cmd_flow(argv) -> int:
    ap = argparse.ArgumentParser(prog="glassbrowser flow",
                                 description="Run an API flow spec and capture every step.")
    ap.add_argument("spec", help="flow JSON file")
    ap.add_argument("-o", "--out", default=None, help="capture output path")
    ap.add_argument("-v", "--var", action="append", default=[], metavar="NAME=VALUE",
                    help="set a flow variable (repeatable)")
    ap.add_argument("--impersonate", default="chrome")
    ap.add_argument("--timeout", type=float, default=60.0)
    ap.add_argument("--insecure", action="store_true")
    ap.add_argument("-q", "--quiet", action="store_true")
    ap.add_argument("--no-color", action="store_true")
    ap.add_argument("--list-vars", action="store_true", help="show required variables and exit")
    a = ap.parse_args(argv)

    from .flows import load_flow, FlowRunner
    spec = load_flow(a.spec)
    overrides = {}
    for item in a.var:
        if "=" not in item:
            print(f"invalid --var {item!r}, expected NAME=VALUE", file=sys.stderr)
            return 2
        k, v = item.split("=", 1)
        overrides[k.strip()] = v

    if a.list_vars:
        print(f"flow: {spec.name}")
        for st in spec.steps:
            print(f"  {st.method:<6} {st.id}")
        print("\nvariables:")
        for k, v in (spec.vars or {}).items():
            print(f"  {k:<28} default={v!r}")
        return 0

    async def go():
        rec = Recorder(echo=not a.quiet, color=False if a.no_color else None)
        browser = GlassBrowser(impersonate=a.impersonate, timeout=a.timeout,
                               verify=not a.insecure, recorder=rec, depth=0)
        try:
            runner = FlowRunner(browser)
            out = await runner.run(spec, overrides)
        finally:
            await browser.close()

        rec.header("FLOW VARIABLES")
        for k, v in out["vars"].items():
            shown = v if len(str(v)) <= 60 else str(v)[:32] + "..."
            rec._print(f"  {rec.c.dim(k.ljust(30))} {shown}")

        path = a.out or f"flow-{spec.name}.json"
        rec.write_json(path, {"flow": spec.to_dict(), "vars": out["vars"]})
        rec._print()
        rec._print(f"  {rec.c.bold('capture written')}  {rec.c.green(path)}  "
                   f"{rec.c.dim(f'({os.path.getsize(path):,} bytes)')}")
        return 0

    try:
        return asyncio.run(go())
    except KeyboardInterrupt:
        print("\ninterrupted", file=sys.stderr)
        return 130


def main(argv=None) -> int:
    argv = list(sys.argv[1:] if argv is None else argv)
    if argv and argv[0] == "learn":
        return cmd_learn(argv[1:])
    if argv and argv[0] == "flow":
        return cmd_flow(argv[1:])
    args = build_parser().parse_args(argv)
    try:
        return asyncio.run(run(args))
    except KeyboardInterrupt:
        print("\ninterrupted", file=sys.stderr)
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
