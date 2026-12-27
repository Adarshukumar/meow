#!/usr/bin/env python3
"""Deep extractor for Soul Browser 1.4.13 (APKMirror build).
Produces:
 - reports/deep-1413/code/soul-smali-1.4.13.zip  (every com.mycompany.app.* class, disassembled)
 - reports/deep-1413/data/behavior-index.json    (per-class fields/methods/calls/strings)
 - reports/deep-1413/data/api-usage.json         (interesting APIs -> Soul callers)
Run with androguard venv: /tmp/venv-ag/bin/python analysis/deep_extract_1413.py
"""
import logging, sys, os, json, zipfile, re, collections, time
try:
    from loguru import logger; logger.disable("androguard")
except Exception: pass
logging.disable(logging.CRITICAL)
from androguard.misc import AnalyzeAPK

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APK = os.path.join(ROOT, "com.mycompany.app.soulbrowser_1.4.13-413_minAPI21(arm64-v8a,armeabi-v7a,x86,x86_64)(nodpi)_apkmirror.com.apk")
OUT = os.path.join(ROOT, "reports", "deep-1413")
os.makedirs(os.path.join(OUT,"data"), exist_ok=True); os.makedirs(os.path.join(OUT,"code"), exist_ok=True)
PREFIX = "Lcom/mycompany/app/"

t0=time.time()
a, d, dx = AnalyzeAPK(APK)
print(f"loaded in {time.time()-t0:.0f}s pkg={a.get_package()} v={a.get_androidversion_name()} main={a.get_main_activity()}", flush=True)

# interesting API substrings -> tag
API_TAGS = {
 "webview_loadUrl": ["WebView;->loadUrl", "WebView;->postUrl", "WebView;->loadData"],
 "webview_settings": ["WebSettings;->", "setJavaScriptEnabled", "setDomStorageEnabled", "setUserAgentString", "setMixedContentMode", "setAllowFileAccess"],
 "webview_client_callbacks": ["shouldOverrideUrlLoading", "onPageFinished", "onPageStarted", "doUpdateVisitedHistory", "onReceivedError", "onRenderProcessGone"],
 "webchrome_callbacks": ["onProgressChanged", "onShowFileChooser", "onCreateWindow", "onCloseWindow", "onReceivedTitle", "onGeolocationPermissionsShowPrompt"],
 "js_interface": ["addJavascriptInterface", "JavascriptInterface"],
 "evaluate_javascript": ["evaluateJavascript", "loadUrl(Ljava/lang/String;)", "javascript:"],
 "vpn_service": ["VpnService", "establish(", "Builder;->addAddress", "protect("],
 "torrent": ["jlibtorrent", "TorrentStream", "add_torrent", "SessionManager"],
 "cast": ["CastContext", "SessionManager", "RemoteMediaClient", "MediaRoute"],
 "mlkit_ocr": ["TextRecognition", "TextRecognizer", "InputImage"],
 "mlkit_barcode": ["BarcodeScanning", "GmsBarcodeScanner", "BarcodeScannerOptions"],
 "tts": ["TextToSpeech", "speak("],
 "billing": ["BillingClient", "queryPurchases", "launchBillingFlow"],
 "admob": ["AdView;", "InterstitialAd", "RewardedInterstitialAd", "NativeAd", "MobileAds"],
 "sqlite": ["execSQL", "SQLiteDatabase", "rawQuery"],
 "sharedprefs": ["SharedPreferences", "getSharedPreferences"],
 "mediastore": ["MediaStore", "ContentResolver;->query"],
 "download_http": ["HttpURLConnection", "DownloadManager", "OkHttpClient", "openConnection"],
 "biometric": ["BiometricPrompt", "Fingerprint"],
 "wallpaper": ["WallpaperManager", "setBitmap", "setResource"],
 "install_apk": ["canRequestPackageInstalls", "ACTION_VIEW.*apk", "install"],
 "file_provider": ["FileProvider", "getUriForFile"],
 "notification": ["NotificationManager", "NotificationCompat", "createNotificationChannel"],
 "intent_start": ["startActivity", "startForegroundService", "startService"],
 "clipboard": ["ClipboardManager", "setPrimaryClip"],
 "toast_dialog_ui": ["Landroid/widget/Toast", "AlertDialog", "setOnClickListener", "Landroid/view/View;->setOnTouchListener"],
 "gesture": ["GestureDetector", "onTouchEvent", "onInterceptTouchEvent", "dispatchTouchEvent"],
 "webview_create": ["Landroid/webkit/WebView;-><init>", "WebView("],
 "cookie": ["CookieManager", "setCookie", "flush"],
 "permission_request": ["requestPermissions", "checkSelfPermission"],
 "camera": ["android/hardware/camera", "Camera;->", "ImageCapture", "CameraX"],
 "gdrive": ["gdrive", "GoogleDrive", "DriveClient"],
 "zip_comic_pdf": ["ZipInputStream", "PdfRenderer", "ZipFile"],
 "picture_in_picture": ["enterPictureInPictureMode", "PictureInPictureParams"],
 "texttospeech_js": ["onTextDet", "myTts"],
}

def field_info(f):
    try: return {"name": f.get_name(), "descriptor": f.get_descriptor(), "access": f.access_flags_string if hasattr(f,'access_flags_string') else str(getattr(f,'access_flags',''))}
    except Exception: return {"name": str(f), "descriptor": "", "access": ""}

classes_out = []
api_usage = collections.defaultdict(list)  # tag -> set of "Class.method"
smali_zip_path = os.path.join(OUT, "code", "soul-smali-1.4.13.zip")
zf = zipfile.ZipFile(smali_zip_path, "w", zipfile.ZIP_DEFLATED, compresslevel=6)
all_classes = [c for c in dx.get_classes() if c.name.startswith(PREFIX)]
print(f"soul classes: {len(all_classes)}", flush=True)
stats = {"methods":0, "instructions":0, "invocations":0}
for idx, ca in enumerate(all_classes):
    vm = ca.get_vm_class(); cname = ca.name
    if idx % 1000 == 0: print(f"[{idx}/{len(all_classes)}] {cname} elapsed={time.time()-t0:.0f}s", flush=True)
    try: super_name = vm.get_superclassname()
    except Exception: super_name = None
    try: ifaces = list(vm.get_interfaces() or [])
    except Exception: ifaces = []
    try: fields = [field_info(f) for f in vm.get_fields()]
    except Exception: fields = []
    methods_out = []; class_strings = set(); class_calls = set()
    smali_lines = [f".class public {cname}", f".super {super_name or 'Ljava/lang/Object;'}", f".source \"{cname.split('/')[-1].strip(';')}.java\""]
    for it in ifaces: smali_lines.append(f".implements {it}")
    for f in fields: smali_lines.append(f".field public {f['access']} {f['name']}:{f['descriptor']}")
    for vm_m in vm.get_methods():
        try:
            mname = vm_m.get_name(); desc = vm_m.get_descriptor()
            try: access = vm_m.get_access_flags_string()
            except Exception: access = ''
        except Exception:
            continue
        code = None
        try: code = vm_m.get_code()
        except Exception: pass
        insns = []
        calls = set(); strs = set()
        if code is not None:
            try:
                for ins in code.get_bc().get_instructions():
                    iname = ins.get_name(); out = ins.get_output()
                    insns.append((iname, out))
                    if iname.startswith("const-string"):
                        # output like: vX, "string"
                        mm = re.search(r'"(.*)"\s*$', out, re.S)
                        if mm: strs.add(mm.group(1))
                    if iname.startswith("invoke-"):
                        calls.add(out.split(", ",1)[-1] if ", " in out else out)
            except Exception:
                pass
        stats["methods"] += 1; stats["instructions"] += len(insns); stats["invocations"] += len(calls)
        full = f"{cname}->{mname}{desc}"
        class_strings.update(s for s in strs if len(s)>=3)
        class_calls.update(calls)
        for tag, needles in API_TAGS.items():
            for call in calls:
                for nd in needles:
                    if nd in call:
                        if len(api_usage[tag]) < 600: api_usage[tag].append(full)
                        break
                else: continue
                break
        mrec = {"name": mname, "descriptor": desc, "access": access, "instr_count": len(insns),
                "calls": sorted(calls)[:120], "strings": sorted(s for s in strs if len(s)>=3)[:60]}
        methods_out.append(mrec)
        smali_lines.append(f"\n.method {access} {mname}{desc}")
        for iname, out in insns:
            smali_lines.append(f"    {iname} {out}")
        smali_lines.append(".end method")
    rel = cname[1:-1] + ".smali"
    zf.writestr(rel, "\n".join(smali_lines))
    classes_out.append({"class": cname, "superclass": super_name, "interfaces": ifaces,
                        "fields": fields, "methods": methods_out,
                        "strings": sorted(class_strings)[:250], "call_targets": sorted(class_calls)[:300]})
zf.close()
print(f"smali zip done {os.path.getsize(smali_zip_path)/1e6:.1f} MB stats={stats} elapsed={time.time()-t0:.0f}s", flush=True)
with open(os.path.join(OUT,"data","behavior-index.json"),"w",encoding="utf-8") as f:
    json.dump({"apk": os.path.basename(APK), "package": a.get_package(), "version": a.get_androidversion_name(),
               "stats": stats, "classes": classes_out}, f, indent=1, ensure_ascii=False)
with open(os.path.join(OUT,"data","api-usage.json"),"w",encoding="utf-8") as f:
    json.dump({k: sorted(set(v)) for k,v in sorted(api_usage.items())}, f, indent=1, ensure_ascii=False)
print("DONE", time.time()-t0)
