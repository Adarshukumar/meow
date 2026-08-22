"""CFC v5 — Classification"""
import logging
log = logging.getLogger("cfc")
RESET = ["reset by peer","connection reset","Failed to WS_SEND","Connection refused","Broken pipe"]
BLOCKED = ["Blocked for:","code interpreter abuse","content filter","cannot answer","abuse detected"]
TIMEOUT = ["timeout","timed out","no response"]
def classify(e):
    s = str(e).lower()
    for p in RESET:
        if p.lower() in s: return "reset"
    for p in TIMEOUT:
        if p.lower() in s: return "timeout"
    for p in BLOCKED:
        if p.lower() in s: return "blocked"
    return "unknown"
def is_blocked(t):
    for p in BLOCKED:
        if p.lower() in t.lower(): return True
    return False
