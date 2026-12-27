#!/usr/bin/env python3
"""Decompile ALL top-level Soul classes (no '$') of 1.4.13 to pseudo-Java."""
import logging, os, json, time, signal
try:
    from loguru import logger; logger.disable("androguard")
except Exception: pass
logging.disable(logging.CRITICAL)
from androguard.misc import AnalyzeAPK
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APK = os.path.join(ROOT, "com.mycompany.app.soulbrowser_1.4.13-413_minAPI21(arm64-v8a,armeabi-v7a,x86,x86_64)(nodpi)_apkmirror.com.apk")
OUT = os.path.join(ROOT, "reports", "deep-1413", "code", "java-all")
os.makedirs(OUT, exist_ok=True)
class TO(Exception): pass
signal.signal(signal.SIGALRM, lambda s,f: (_ for _ in ()).throw(TO()))
t0=time.time(); a,d,dx = AnalyzeAPK(APK); print(f"loaded {time.time()-t0:.0f}s", flush=True)
tops = sorted({c.name for c in dx.get_classes() if c.name.startswith("Lcom/mycompany/app/") and "$" not in c.name})
print("top-level classes:", len(tops), flush=True)
results=[]
for i,name in enumerate(tops):
    short = name[1:-1].replace("/",".")
    fn = os.path.join(OUT, short+".java.txt")
    if os.path.exists(fn) and os.path.getsize(fn)>50:
        results.append({"class":name,"status":"exists"}); continue
    ca = dx.get_class_analysis(name)
    if not ca: results.append({"class":name,"status":"missing"}); continue
    vm = ca.get_vm_class(); t1=time.time(); signal.setitimer(signal.ITIMER_REAL, 60)
    try:
        src = vm.get_source(); signal.setitimer(signal.ITIMER_REAL, 0)
        with open(fn,"w",encoding="utf-8",errors="ignore") as f: f.write(src or "")
        results.append({"class":name,"status":"ok","chars":len(src or ""),"secs":round(time.time()-t1,2)})
    except TO:
        signal.setitimer(signal.ITIMER_REAL, 0); results.append({"class":name,"status":"timeout60s"}); print("TIMEOUT",short,flush=True)
    except Exception as e:
        signal.setitimer(signal.ITIMER_REAL, 0); results.append({"class":name,"status":f"error:{type(e).__name__}"})
    if i%100==0: print(f"[{i}/{len(tops)}] {short} elapsed={time.time()-t0:.0f}s", flush=True)
with open(os.path.join(OUT,"_decompile-all-manifest.json"),"w") as f: json.dump(results,f,indent=1)
ok=sum(1 for r in results if r["status"] in ("ok","exists"))
print(f"DONE ok={ok}/{len(results)} total {time.time()-t0:.0f}s")
