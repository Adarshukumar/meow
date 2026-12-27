#!/usr/bin/env python3
"""Decompile (Androguard DAD pseudo-Java) the core Soul classes of 1.4.13.
Output: reports/deep-1413/code/java-core/<Class>.java.txt + manifest json."""
import logging, os, json, time, signal, traceback
try:
    from loguru import logger; logger.disable("androguard")
except Exception: pass
logging.disable(logging.CRITICAL)
from androguard.misc import AnalyzeAPK

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APK = os.path.join(ROOT, "com.mycompany.app.soulbrowser_1.4.13-413_minAPI21(arm64-v8a,armeabi-v7a,x86,x86_64)(nodpi)_apkmirror.com.apk")
OUT = os.path.join(ROOT, "reports", "deep-1413", "code", "java-core")
os.makedirs(OUT, exist_ok=True)

CORE = [
 "Lcom/mycompany/app/main/MainApp;", "Lcom/mycompany/app/main/MainUtil;", "Lcom/mycompany/app/main/MainUri;",
 "Lcom/mycompany/app/main/MainActivity;", "Lcom/mycompany/app/main/MainConst;", "Lcom/mycompany/app/main/MainLauncher;",
 "Lcom/mycompany/app/main/MainPermission;", "Lcom/mycompany/app/main/MainDownSvc;", "Lcom/mycompany/app/main/MainDownSvcNew;",
 "Lcom/mycompany/app/main/MainDownSvcOld;", "Lcom/mycompany/app/main/MainFilterSvc;", "Lcom/mycompany/app/main/MainListView;",
 "Lcom/mycompany/app/main/MainListView2;", "Lcom/mycompany/app/main/MainNative;", "Lcom/mycompany/app/main/MainTorrentLauncher;",
 "Lcom/mycompany/app/web/WebViewActivity;", "Lcom/mycompany/app/web/WebNestView;", "Lcom/mycompany/app/web/WebNestFrame;",
 "Lcom/mycompany/app/web/WebLauncher;", "Lcom/mycompany/app/web/WebShortTab;", "Lcom/mycompany/app/web/WebShortcut;",
 "Lcom/mycompany/app/web/WebClean;", "Lcom/mycompany/app/web/WebVideoFull;", "Lcom/mycompany/app/web/WebTransControl;",
 "Lcom/mycompany/app/web/WebTransOcrCtrl;", "Lcom/mycompany/app/web/WebCrashView;", "Lcom/mycompany/app/web/WebSearch;",
 "Lcom/mycompany/app/vpn/VpnSvc;", "Lcom/mycompany/app/torrent/Torrent;", "Lcom/mycompany/app/torrent/TorrentStream;",
 "Lcom/mycompany/app/torrent/TorrentUtil;", "Lcom/mycompany/app/cast/CastUtil;", "Lcom/mycompany/app/cast/CastServer;",
 "Lcom/mycompany/app/db/DbUtil;", "Lcom/mycompany/app/db/book/DbAdsCmd;", "Lcom/mycompany/app/db/book/DbBookPass;",
 "Lcom/mycompany/app/db/book/DbBookTab;", "Lcom/mycompany/app/help/PayHelper;", "Lcom/mycompany/app/view/MyAdNative;",
 "Lcom/mycompany/app/setting/SettingMain;", "Lcom/mycompany/app/setting/SettingVpn;", "Lcom/mycompany/app/setting/SettingPay;",
 "Lcom/mycompany/app/setting/SettingBackup;", "Lcom/mycompany/app/barcode/BarcodeActivity;",
 "Lcom/mycompany/app/video/VideoActivity;", "Lcom/mycompany/app/editor/EditorActivity;",
 "Lcom/mycompany/app/image/ImageViewActivity;", "Lcom/mycompany/app/image/ImageViewPdf;",
 "Lcom/mycompany/app/main/image/MainImagePreview;", "Lcom/mycompany/app/ocr/OcrDetector;",
 "Lcom/mycompany/app/gdrive/GdriveManager;", "Lcom/mycompany/app/gdrive/DataGdrive;",
 "Lcom/mycompany/app/down/DownParseM3u8;", "Lcom/mycompany/app/down/DownParseList;",
 "Lcom/mycompany/app/dialog/DialogDownUrl;", "Lcom/mycompany/app/lock/FingerActivity;",
 "Lcom/mycompany/app/widget/WidgetSearchActivity;", "Lcom/mycompany/app/db/book/DbBookScript;",
 "Lcom/mycompany/app/script/DownloadHelper;",
]
class TO(Exception): pass
def handler(sig, frm): raise TO()
signal.signal(signal.SIGALRM, handler)

t0=time.time()
a,d,dx = AnalyzeAPK(APK)
print(f"loaded {time.time()-t0:.0f}s", flush=True)
results=[]
for name in CORE:
    ca = dx.get_class_analysis(name)
    if not ca: print("MISSING", name, flush=True); results.append({"class":name,"status":"missing"}); continue
    vm = ca.get_vm_class()
    short = name[1:-1].replace("/",".")
    fn = os.path.join(OUT, short+".java.txt")
    if os.path.exists(fn) and os.path.getsize(fn)>100:
        print("SKIP exists", short, flush=True); results.append({"class":name,"status":"exists"}); continue
    t1=time.time(); signal.alarm(120)
    try:
        src = vm.get_source()
        signal.alarm(0)
        with open(fn,"w",encoding="utf-8",errors="ignore") as f: f.write(src or "")
        print(f"OK {short} {len(src or '')} chars {time.time()-t1:.1f}s", flush=True)
        results.append({"class":name,"status":"ok","chars":len(src or ""),"secs":round(time.time()-t1,1)})
    except TO:
        signal.alarm(0); print(f"TIMEOUT {short} after {time.time()-t1:.0f}s", flush=True)
        results.append({"class":name,"status":"timeout120s"})
    except Exception as e:
        signal.alarm(0); print(f"ERR {short}: {type(e).__name__}: {e}", flush=True)
        results.append({"class":name,"status":f"error:{type(e).__name__}:{e}"[:200]})
with open(os.path.join(OUT,"_decompile-manifest.json"),"w") as f: json.dump(results,f,indent=1)
print("DONE total", time.time()-t0)
