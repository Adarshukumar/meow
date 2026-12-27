#!/usr/bin/env python3
"""Integrity verification for Soul Browser 1.4.13 APKMirror APK.
Checks DEX checksums/signatures, manifest->DEX class resolution, resources,
native libs per ABI, assets, and permission-vs-API-usage pairing."""
import zipfile, struct, zlib, hashlib, json, os, sys, collections, re
sys.path.insert(0, os.path.join(os.path.dirname(__file__)))
from analyze_apks import parse_axml, dex_parse

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APK = os.path.join(ROOT, "com.mycompany.app.soulbrowser_1.4.13-413_minAPI21(arm64-v8a,armeabi-v7a,x86,x86_64)(nodpi)_apkmirror.com.apk")
z = zipfile.ZipFile(APK)
checks = []
def chk(name, ok, detail=""):
    checks.append({"check": name, "pass": bool(ok), "detail": detail}); print(("PASS " if ok else "FAIL ")+name+(" :: "+detail if detail else ""))

# 1 DEX integrity
all_classes=set(); dex_rows=[]
for dexname in sorted(n for n in z.namelist() if n.endswith('.dex')):
    data=z.read(dexname)
    magic=data[:8]; csum,=struct.unpack_from('<I', data, 8); sig=data[12:32]
    calc_adler = zlib.adler32(data[12:]) & 0xffffffff
    calc_sha1 = hashlib.sha1(data[32:]).digest()
    info,pairs,_ = dex_parse(data)
    for c,s in pairs: all_classes.add(c)
    row={"dex":dexname,"magic_ok":magic.startswith(b'dex\n'),"adler_ok":calc_adler==csum,"sha1_sig_ok":calc_sha1==sig,
         "classes":info.get("class_def_count"),"file_size_field":struct.unpack_from('<I',data,32)[0],"actual_size":len(data)}
    dex_rows.append(row)
    chk(f"{dexname} header checksum/signature", row["magic_ok"] and row["adler_ok"] and row["sha1_sig_ok"] and row["file_size_field"]==len(data),
        f"classes={row['classes']} adler_ok={row['adler_ok']} sha1_ok={row['sha1_sig_ok']} size_ok={row['file_size_field']==len(data)}")
print(f"total classes in DEX: {len(all_classes)}")
# 2 manifest resolution
_, els = parse_axml(z.read('AndroidManifest.xml'))
comps=[]
for tag,attrs in els:
    if tag in ('activity','service','receiver','provider','activity-alias'):
        nm=attrs.get('name','')
        if nm.startswith('.'): nm="com.mycompany.app.soulbrowser"+nm
        elif '.' not in nm: nm=""
        comps.append((tag,nm,attrs))
missing=[f"{t}:{n}" for t,n,_ in comps if n and ("L"+n.replace('.','/')+";") not in all_classes]
chk("all manifest-declared Soul/library components exist in DEX", len(missing)==0, f"{len(comps)} components, missing={missing[:10]}")
app=[a for t,a in els if t=='application'][0]
chk("Application class exists (MainApp)", ("L"+app.get('name','').replace('.','/')+";") in all_classes, app.get('name',''))
# launcher
launcher=None
cur=None; cur_acts=set(); cur_cats=set()
def flush(c):
    global launcher
    if 'android.intent.action.MAIN' in c[1] and 'android.intent.category.LAUNCHER' in c[2]: launcher=c[0]
for tag,attrs in els:
    if tag=='activity':
        if cur: flush((cur,cur_acts,cur_cats))
        cur=attrs.get('name'); cur_acts=set(); cur_cats=set()
    elif tag=='action' and cur: cur_acts.add(attrs.get('name'))
    elif tag=='category' and cur: cur_cats.add(attrs.get('name'))
if cur: flush((cur,cur_acts,cur_cats))
chk("LAUNCHER activity resolves", launcher is not None and ("L"+launcher.replace('.','/')+";") in all_classes, str(launcher))
# R classes
r_missing=[r for r in ["R;","R$anim;","R$array;","R$color;","R$drawable;","R$id;","R$layout;","R$mipmap;","R$raw;","R$string;","R$style;","R$xml;"]
             if ("Lcom/mycompany/app/soulbrowser/"+r) not in all_classes]
chk("R resource classes present in DEX", len(r_missing)==0, f"missing={r_missing}")
# 3 native libs ELF per ABI
abi_machine={183:"arm64-v8a(AArch64)",40:"armeabi-v7a(ARM)",3:"x86",62:"x86_64"}
libs_by_abi=collections.defaultdict(list)
elf_bad=[]
for n in z.namelist():
    if n.startswith('lib/') and n.endswith('.so'):
        abi=n.split('/')[1]; data=z.read(n)
        mach=struct.unpack_from('<H', data, 18)[0] if len(data)>20 and data[:4]==b'\x7fELF' else None
        libs_by_abi[abi].append(n.split('/')[-1])
        want={"arm64-v8a":183,"armeabi-v7a":40,"x86":3,"x86_64":62}.get(abi)
        if mach!=want: elf_bad.append(f"{n}: machine={mach} want={want}")
for abi in sorted(libs_by_abi): print(f"  ABI {abi}: {sorted(libs_by_abi[abi])}")
chk("native .so ELF machine matches ABI folder (all 4 ABIs)", len(elf_bad)==0, "; ".join(elf_bad[:5]) or "4 ABIs x 4 libs, all matched")
same = len({tuple(sorted(v)) for v in libs_by_abi.values()})==1
chk("same 4 native libs ship for every ABI", same, str({k:len(v) for k,v in libs_by_abi.items()}))
# 4 resources
names=z.namelist()
for dens in ['mdpi-v4','hdpi-v4','xhdpi-v4','xxhdpi-v4','xxxhdpi-v4']:
    chk(f"launcher icon density {dens}", f"res/mipmap-{dens}/ic_launcher.png" in names)
chk("adaptive icon xml present", "res/mipmap-anydpi-v26/ic_launcher.xml" in names)
chk("network_security_config present", any(n.endswith('network_security_config.xml') for n in names))
chk("file_paths (FileProvider) present", any(n.endswith('file_paths.xml') for n in names))
layout_count=len([n for n in names if n.startswith('res/layout') and n.endswith('.xml')])
chk("layout resources present", layout_count>50, f"{layout_count} layout XMLs incl. library layouts (Soul screens mostly code-built)")
# shortcuts target class checked via comps/dex
chk("shortcuts.xml target WebShortTab exists in DEX", "Lcom/mycompany/app/web/WebShortTab;" in all_classes)
# 5 assets
if 'assets/PublicSuffixDatabase.list' in names:
    psl=z.read('assets/PublicSuffixDatabase.list').decode('utf-8',errors='ignore')
    chk("PublicSuffixDatabase asset usable", len(psl.splitlines())>1000, f"{len(psl.splitlines())} public-suffix lines")
else:
    chk("PublicSuffixDatabase asset (absent in 1.4.13 by design; present in 1.4.86+)", False, "asset not shipped in 1.4.13 bundle - cookie/public-suffix handling falls back to WebView/Chromium defaults")

for f in ['assets/notice/privacy_en.txt','assets/notice/tos_en.txt']:
    chk(f"{f} present non-empty", len(z.read(f))>1000, f"{len(z.read(f))} bytes")
chk("shortcut.html template asset present", 'assets/shortcut.html' in names, z.read('assets/shortcut.html')[:40].decode(errors='ignore').replace(chr(10),' '))
# 6 permission vs API usage (from behavior index if present)
bidx_path=os.path.join(ROOT,"reports/deep-1413/data/behavior-index.json")
usage={}
if os.path.exists(bidx_path):
    d=json.load(open(bidx_path))
    allcalls=" ".join(call for c in d["classes"] for m in c["methods"] for call in m["calls"])
    allstr=" ".join(s for c in d["classes"] for s in c["strings"])
    usage={
      "CAMERA (barcode/getUserMedia)": ("BarcodeScanner" in allcalls or "GmsBarcodeScanner" in allcalls),
      "RECORD_AUDIO (WebChromeClient mic)": ("onPermissionRequest" in allcalls or "WebChromeClient" in allcalls),
      "ACCESS_*_LOCATION (geolocation prompt)": "onGeolocationPermissionsShowPrompt" in allcalls,
      "BILLING (PayHelper)": "BillingClient" in allcalls,
      "USE_BIOMETRIC (FingerActivity)": "BiometricPrompt" in allcalls or ("FingerActivity" in allcalls),
      "SET_WALLPAPER (MainImageWallpaper)": "WallpaperManager" in allcalls,
      "QUERY_ALL_PACKAGES (getInstalledPackages)": "getInstalledPackages" in allcalls,
      "REQUEST_INSTALL_PACKAGES (APK install intent)": ("package-archive" in allstr or "canRequestPackageInstalls" in allcalls),
      "POST_NOTIFICATIONS (foreground notifs)": "NotificationManager" in allcalls,
    }
perms={a.get('name') for t,a in els if t=='uses-permission'}
perm_map={"CAMERA (barcode/getUserMedia)":"android.permission.CAMERA","RECORD_AUDIO (WebChromeClient mic)":"android.permission.RECORD_AUDIO",
 "ACCESS_*_LOCATION (geolocation prompt)":"android.permission.ACCESS_FINE_LOCATION","BILLING (PayHelper)":"com.android.vending.BILLING",
 "USE_BIOMETRIC (FingerActivity)":"android.permission.USE_BIOMETRIC","SET_WALLPAPER (MainImageWallpaper)":"android.permission.SET_WALLPAPER",
 "QUERY_ALL_PACKAGES (getInstalledPackages)":"android.permission.QUERY_ALL_PACKAGES","REQUEST_INSTALL_PACKAGES (APK install intent)":"android.permission.REQUEST_INSTALL_PACKAGES",
 "POST_NOTIFICATIONS (foreground notifs)":"android.permission.POST_NOTIFICATIONS"}
for label,used in usage.items():
    declared = perm_map[label] in perms
    chk(f"permission pairing: {label}", declared, f"api_used={used} permission_declared={declared} ({perm_map[label]})")
# 7 manifest sanity
sdk=[a for t,a in els if t=='uses-sdk'][0]
chk("minSdk 21 / targetSdk 34 (Android 14)", sdk.get('minSdkVersion')=='21' and sdk.get('targetSdkVersion')=='34', str(sdk))
man=[a for t,a in els if t=='manifest'][0]
chk("package + versionName 1.4.13 (413)", man.get('package')=='com.mycompany.app.soulbrowser' and man.get('versionName')=='1.4.13', str(man))
out={"apk":"1.4.13 APKMirror","dex":dex_rows,"total_classes":len(all_classes),"components_checked":len(comps),
     "libs_by_abi":{k:sorted(v) for k,v in libs_by_abi.items()},"checks":checks,
     "passed":sum(1 for c in checks if c["pass"]),"failed":sum(1 for c in checks if not c["pass"])}
os.makedirs(os.path.join(ROOT,"reports/deep-1413/data"),exist_ok=True)
with open(os.path.join(ROOT,"reports/deep-1413/data/integrity-1.4.13.json"),"w") as f: json.dump(out,f,indent=1)
print(f"\nRESULT: {out['passed']} passed, {out['failed']} failed of {len(checks)}")
