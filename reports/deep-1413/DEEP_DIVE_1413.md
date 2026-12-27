# Soul Browser 1.4.13 (APKMirror build) — Deep Code Dive

**APK:** `com.mycompany.app.soulbrowser_1.4.13-413_minAPI21(arm64-v8a,armeabi-v7a,x86,x86_64)(nodpi)_apkmirror.com.apk`
**Package / version:** `com.mycompany.app.soulbrowser` · 1.4.13 (413) · minSdk 21 · targetSdk 34
**Signature (from earlier REA pass):** Google bundletool signing + **Play source stamp present** —
this is the only one of the repo's 3 APKs with Play distribution evidence.
**Method:** Androguard 4.1.4 static decompilation/disassembly of all 3 DEX files
(35,646 classes). Soul's own code: **7,436 classes** (incl. inner/lambda classes),
652 top-level classes, 23,293 methods, 552,653 instructions.

> Code is **R8-obfuscated**: class/package names survive (`com.mycompany.app.*`),
> but most method/field names are shortened to 1–2 letters (`a0()`, `D6()`, `mVpnMode`
> lives on as a *preference key string* inside grouped `PrefSet` calls). Framework
> overrides and `@JavascriptInterface` methods keep their real names — those are the
> reliable anchors used below.

---

## 1. Extracted code — where everything is

| Artifact | Contents | Path |
|---|---|---|
| **Readable Java (all top-level classes)** | 652 files, Androguard-DAD pseudo-Java, one per top-level Soul class. 652/652 decompiled OK (max 60 s/class budget; worst was `WebViewActivity` ~2 s). | `reports/deep-1413/code/java-all/<fqcn>.java.txt` |
| **Complete smali (every Soul class)** | All 7,436 classes incl. inner classes/lambdas/anonymous, disassembled instruction-by-instruction (552,653 instructions). Zipped. | `reports/deep-1413/code/soul-smali-1.4.13.zip` |
| **Behavior index** | Per class: superclass, interfaces, fields, every method with its invoked targets + string constants. | `reports/deep-1413/data/behavior-index.json` (21 MB) |
| **API usage map** | Interesting Android/Google APIs → the exact Soul methods that call them. | `reports/deep-1413/data/api-usage.json` |
| **Integrity results** | 34 automated checks (below). | `reports/deep-1413/data/integrity-1.4.13.json` |
| **Reproduce scripts** | Smali+index extractor, Java decompiler, verifier. | `analysis/deep_extract_1413.py`, `analysis/decompile_all_top_1413.py`, `analysis/verify_1413.py` (needs `pip install androguard` in a venv) |

DAD pseudo-Java caveats: types/structure/loops are faithful; some float/int constants
render wrong (`1111490560 * density` really means a float dp value), synthetic fields
(`P0` etc.) appear, and generics sometimes collapse to raw types. For exact semantics
always cross-check the smali zip.

**Biggest classes (the app's engines):**
`WebViewActivity` (449 methods / 23,243 instr — the whole browser shell),
`MainUtil` (489 / 15,215 — god-helper: permissions, intents, cookies, files),
`WebClean` (70 / 7,166 — page cleaner/adblock DOM surgery),
`MainListView` (69 / 4,168 — main panel UI), `MainDownSvc` (45 / 4,090 — download engine),
`WebNestView` (130 / 2,653 — per-tab WebView), `OcrDetector` (42 / 3,061 — OCR overlay),
`VideoActivity` (104 / 3,661), `SettingMain` (14 / 2,120 — settings root, 247 item refs).

## 2. Startup flow — from launcher tap to browser

```
Launcher ─► web.WebViewActivity  (MAIN/LAUNCHER, PiP-capable)
              onCreate():
                SplashScreen.installSplashScreen
                MainApp.q(ctx) → reset transient state (j…r, z1, A1)
                PrefWeb.O suggestion-engine default (MainUtil.I4() probe → 1 or 2, saved via PrefSet group 14 "mSugEng")
                if VPN pref on (PrefTts.v) → MainApp.N()  (re-start VPN service state)
                d0(34,0) d0(0,0) d0(1,0) … d0(39,0)   ← ~22 permission/result registrations (MainActivity.d0 dispatcher)
                setContentView(R.layout.web_view_layout)   ← main shell IS an XML layout; contents inflated in code
                MainApp.y(resources)                        ← theme/dark application
                first-run? PrefSync.g==false → MainUtil.N6() onboarding, else pre-draw listener + V6/O6 init
```

Around the edges:

- **`main.MainApp` (Application, 139 fields)** — central god-object: holds every
  `DataBook*` in-memory model, the shared `ExecutorService` (`j(ctx)`), clipboard,
  `CookieManager`, `NotificationManager`, `LayoutInflater` singletons, dp constants
  (S0…q1 computed from density in `onCreate`), and `MyLifeCycle` activity-lifecycle
  callbacks (foreground/background tracking). `onCreate()` first loads all prefs
  (`PrefSync.r(ctx,0)`), zeroes session state, registers lifecycle callbacks.
- **`main.MainActivity` (base of almost every screen)** — ~30
  `ActivityResultLauncher` fields; results funnel into one override point
  `a0(requestCode, resultCode, intent)`; background work via `b0(Runnable)`
  onto the app executor; main-thread work via Handler `E0`; helpers for
  decor view / window insets / portrait-landscape detection (`Z()`).
- **Gate activities** (all extend `MainActivity`, no UI of their own — they
  delegate to dialogs/helpers then `finish()`):
  - `web.WebLauncher` — default-browser entry (`VIEW http/https`, `WEB_SEARCH`,
    `SEND text/plain`): builds the browser intent via `MainUtil.V3()`, forwards
    `EXTRA_PATH`/`EXTRA_EXT`, sets `EXTRA_LAUNCH_LOCK` when app-lock is on.
  - `web.WebShortTab` — launcher shortcuts: action
    `…ACTION_TAB_SECRET` flips `PrefSync.h` (secret mode) before opening.
  - `main.MainLauncher` — notification-tap entry (`EXTRA_NOTI`/`EXTRA_TYPE`):
    routes deep links to `VideoActivity` or opens `DialogOpenType`.
  - `main.MainPermission` — permission priming + APK-install flow: request codes
    21–26 toast granted/denied (`R$string.permission_granted/denied`); code 27 →
    storage check `MainUtil.x5(ctx,6)`; code 28 → install permission, then on
    resume fires `MainUtil.e4(…, "application/vnd.android.package-archive", …)`.
  - `main.MainTorrentLauncher` — `VIEW application/x-bittorrent` → torrent flow (§5).

## 3. Browser core — how a page actually loads & reacts

**Per-tab WebView:** `web.WebNestView extends WebView` (147 fields, 130 methods) —
one instance per tab, with save/restoreState for session restore and a
`WebViewListener` (`b(x,y,…)Z` touch handling, `d(i)`, `f()`, `g(url)`).
`WebViewActivity` itself carries ~897 fields (every toolbar/menu/panel view ref).

**Settings applied on the (single) WebView creation path** — evidence in
`api-usage.json → webview_settings` + `WebViewActivity` calls:
`setJavaScriptEnabled`, `setDomStorageEnabled`, `setDatabaseEnabled`,
`setAllowFileAccess[FromFileURLs]`, `setAllowUniversalAccessFromFileURLs`,
`setSupportMultipleWindows`, `setJavaScriptCanOpenWindowsAutomatically`,
`setSupportZoom`/`setBuiltInZoomControls`/`setDisplayZoomControls`, `setTextZoom`,
`setLoadsImagesAutomatically`, `setMediaPlaybackRequiresUserGesture`,
`setMixedContentMode`, `setLoadWithOverviewMode`/`setUseWideViewPort`,
`setUserAgentString` (per-tab: `DbBookAgent.b(ctx, tabId)` profiles).
Third-party cookies via `CookieManager.setAcceptThirdPartyCookies` (in `WebNestView`).

**Clients:** main `WebViewActivity$LocalWebViewClient` implements
`shouldOverrideUrlLoading` (both overloads) + `shouldInterceptRequest` (adblock
choke-point, §4) + `onReceivedError`; `LocalChromeClient` implements
`onGeolocationPermissionsShowPrompt` (+ progress/title/file-chooser/window creation
in the wider client family). 25 helper WebViews (`WebLoadView`, `WebSnsInsta/Twit`,
`WebEmg*`/`WebHmg*`, `WebReadTask`, translate/news dialogs…) each have their own
`LocalWebViewClient` clones — Soul spawns a **hidden WebView per background task**
(load page → scrape HTML → report back).

**JS bridge:** every WebView registers `addJavascriptInterface(obj, "android")`.
The main activity's bridge (`WebViewActivity$WebAppInterface`) exposes **27 callbacks**:
HTML capture (`onDocHtml/onLoadHtml/onReadHtml/onViewHtml/onCheckHtml/onSrcHtml`),
media detection (`onVidDet/onVideoResult/onVideoPaused/onVideoAddListener`,
YouTube-aware `onYouLoaded/onYouPaused` in `VideoActivity`), page-element detection
(`onManaDet/onManaView/onPstDet/onPhPstDet/onSnsDet/onStoryData/onStoryHtml`),
input (`onPassClick/onPassResult` → password autofill, `onTextDet` → TTS marking,
`onLongPressed/onSlideDet` → gestures, `onThemeDet` → page theme-color),
blob handling (`onBlobDown/onBlobRead`), generic (`onJsResult(tag,val)`,
`onObserDet` MutationObserver reports). Helper bridges are single-purpose subsets
(e.g. Instagram `onInstaData`, Twitter `onTwitData/onTwitImage`, image preview
`onBlobRead`). Injected scripts live partly in DEX strings (site-specific scrapers:
YouTube `iframe#ytplayer`, Reddit `shreddit-player`, video-element sniffing) and
partly in native `libmyutil.so` (form/captcha heuristics, §8).

**Tabs & data (directly in `WebViewActivity`):** `DbBookTab` CRUD
(`g/k/i/x/w/A/y` — create/close/move/group tabs), `DbBookPass.e(ctx,host)` lookup
for autofill, `DbBookPms.e` per-site permission save, `DbBookAgent.b` UA profile,
`DbBookWeb.i` bookmark state, `DbBookRecent.i`. Storage pattern for all of them:
each `DbBook* extends SQLiteOpenHelper` (own `.db` file + `CREATE TABLE` in
`onCreate`), static transactional helpers in `DbUtil` (insert/update/delete/query
wrapped in transactions). Preferences: static fields on `Pref*` classes persisted
by `PrefSet.d/f(groupId, ctx, key, value)` into grouped SharedPreferences
(e.g. group 12 = VPN `mVpnMode`, group 14 = web `mSugEng`).

## 4. Adblock + filter engine

- **Network layer:** `WebViewActivity$LocalWebViewClient.shouldInterceptRequest`
  consults filter lists; subscriptions (~35 EasyList mirrors — full URL list in
  `reports/data/com_mycompany…json → urls`) are downloaded/updated by
  `DialogUpdateFilter`/`MainFilterSvc` (`DbBookFilter` storage, `ListBookFilter` UI).
- **DOM layer:** `WebClean` (7,166 instr) + `DbAdsCmd` (`_host,_ele,_doc` rules)
  hide elements per-site; `DialogBlockImage/DialogBlockLink`, `DbBookBlock`
  (blocked-image table) back the long-press "block this" actions.
- **Settings surface:** `ads_block`, `ads_filter`, `ads_white` (whitelist),
  cookie-consent accept (`accept_cookie`), AMP blocker (`block_amp`), SSL block
  (`block_ssl`) — all `R$string`s wired in `SettingMain`.

## 5. Downloads, video sniffing & torrent

- **Sniff → dialog:** `DialogDownUrl` is the dispatcher. Its site tags reveal the
  parser fleet: `m3u8:`, `torrent:`, `reddit:`, `kakao/kakao2:`, `naver.com`,
  `vimeo2:`, `dzen2:`, `mix:`, `avgle.com`, `coomer.party`, `blob:`; it also
  sniffs `.mp4/.m3u8/.aac/.pdf` + MIME `video/*, image/*, application/pdf,
  application/x-bittorrent`. Parsers: `down.DownParseM3u8` (real HLS parser:
  `#EXT-X-STREAM-INF` variants with `BANDWIDTH/RESOLUTION`, `#EXT-X-KEY`,
  `#EXT-X-MAP`, `#EXTINF` segments, gzip), `DownParseList`, `DownParseTsfile`,
  `DownParseReddit/Vimeo/Kakao/Dzen`, savers `DownSaveAudio/Image/Path/Split/Zip`.
- **Engine:** `MainDownSvc` (plain Object, 45 methods) wrapped by two shells —
  `MainDownSvcOld` (classic `Service`) and `MainDownSvcNew` (`JobService`,
  returns `true` = work continues). Persistence: `DbBookDown_table`
  (`_url,_path,_name,_dir,_dname,_size,_status,_type,_fast,_read,_secret…`),
  notification actions `ACTION_DOWN_PAUSE/CANCEL/RETRY/DELETE/COMPLETE`,
  size formatting (`%.1f GB/MB/KB`), DASH handling (`DASHPlaylist.mpd`,
  split `_mp4_hd.mp4` + `_mp4_hd.audio.mp4` files merged by `DownSaveSplit`).
- **Torrent:** `torrent.TorrentStream` (threads literally named `TORRENT_THREAD`
  / `STREAM_THREAD`, `SessionManager`, DHT listener `TorAlertDhtListener`,
  add-listener `TorAlertAddListener`) + `Torrent` (libtorrent `AlertListener`:
  state alerts → `TorrentListener.b()`, progress alerts throttled to 500 ms →
  `e(torrent, progress)`; `b()` subscribes to exactly 2 alert types).
  Native engine: `libjlibtorrent-1.2.19.0.so` via FrostWire JNI bindings.
  `.torrent` intents land in `MainTorrentLauncher`; `torrent:` URLs inside
  `DialogDownUrl`/`MainDownSvc` strings show in-app magnet/torrent downloads too.

## 6. VPN — verified mechanism (corrects the earlier general-audit wording)

`VpnSvc extends VpnService implements protect.Protector` (the tun2socks callback):
states 0=idle, 1=connecting, 2=active, 3=teardown; foreground notification
"vpn_active" (group `NOTI_GROUP_VPN`); `VpnService.prepare()` gate before start.

`VpnAdapter` builds the TUN:
```java
new VpnService.Builder(svc)
  .setSession("Soul DNS").setMtu(1500)
  .addAddress("10.111.222.1", 24).addRoute("0.0.0.0", 0)
  .addDnsServer("10.111.222.3")
  .addAllowedApplication(ownPackage).allowBypass()
  .establish();
// then, in Go (libgojni.so = go-tun2socks + intra):
Tun2socks.newDoHTransport(serverUrl, serverIps, protector, 0, listener)
Tun2socks.connectIntraTunnel(tunFd, "10.111.222.3:53", transport, …)
```
So in 1.4.13 the VPN is a **DNS-over-HTTPS tunnel**: device traffic enters the TUN,
DNS is resolved through the chosen DoH server. Server choice (`VpnAdapter.c()`):
either one of **18 presets** (arrays `R$array.names/urls/ips/server_websites`,
index in `PrefTts.w`, default `url0/ips0`) or a **custom** entry (`PrefTts.x`=URL,
`PrefTts.y`=IPs, validated as 4 comma parts, `"x"` = empty slot). UI:
`SettingVpn` (rows: vpn / vpn_server picker popup with all 18 names / visit_site)
+ `DialogEditVpn` (custom server editor; it also does your own HTTP probe with
`HttpURLConnection` — `download_http` hits). **Not** a commercial VPN and not a
generic SOCKS proxy in this build.

## 7. UI reaction patterns (how screens respond to the user)

- **Settings screens (all 42):** hierarchy
  `MainActivity → setting.CastActivity → SettingActivity → Setting*`.
  `CastActivity` is the cast host (holds `CastContext/Session`, `WebCastView`,
  `MediaRouteButton`, mini-controller frames `cast_frame_icon/ctrl` — injected
  when `PrefMain.n` cast-on is enabled, so *settings screens themselves* can
  carry the cast mini-controller).
  `SettingActivity.A0(layoutId, titleRes)` builds the shell: `MyStatusRelative`
  root + `MyHeaderView` (back chevron `outline_chevron_left_{black,dark}_24`
  switched by the global dark flag `MainApp.B1`, title `TextView`) +
  `MyRecyclerView` with `MyManagerLinear`. Each screen supplies rows via a static
  `E0(ctx) → ArrayList<SettingItem(kind, group, index, labelRes, subRes, icon)>`;
  taps land in `H0(index, bool)` which persists via `PrefSet.d(group,…)` and
  refreshes the row (`adapter.x(1, value)`). Popup pickers are plain
  `PopupMenu`s themed light/dark (`MenuThemeDark` wrapper) — see `SettingVpn.D0`.
- **Browser chrome:** one XML root (`R$layout.web_view_layout`), everything else
  code-built: address bar, tab bar/grid (`WebTabAdapter`, `WebTabBarAdapter`),
  bottom sheets (`MyDialogBottom` subclasses, e.g. `DialogDownUrl`), panels
  (`MainListView`/`MainListView2` — downloads/albums/cast/memo/search drawers),
  snackbar-like toasts via `MainUtil.x7`. Touch: `WebNestView.dispatchTouchEvent`
  + `WebViewListener.b()` feed the gesture system (`DialogSetGesture` writes
  per-gesture actions into `DbBookGesture`); `dispatchTouchEvent` overrides exist
  in ~all dialogs so panels dismiss on outside-touch consistently.
- **Dialogs as features:** 2,842 dialog-package classes (incl. inners) — nearly
  every feature is a bottom-sheet dialog constructed in its own class
  (`DialogSetAdblock/Vpn/Tts/Trans…`, `DialogBackupSave/Load`,
  `DialogPayQuiz`, `DialogCast/Guide`, `DialogBlockImage/Link`…).
- **Lock:** `FingerActivity` uses `BiometricPrompt` (via `FingerActivity$1/$5`),
  alongside Pattern/PIN/Password activities; `WebLauncher` propagates
  `EXTRA_LAUNCH_LOCK` so deep-dived launches still hit the lock.

## 8. Remaining subsystems (verified call evidence)

- **Cast:** `cast.CastUtil/CastServer/CastLocal/CastOptionsProvider` +
  `wview.WebCastView`; session flow in `CastActivity` listeners
  (`MyCastListener/MySessionListener/MyStateListener`); 40 Soul call sites in
  `api-usage.json → cast`. Manifest: `ExpandedControlsActivity` + cast
  `ReconnectionService`/`MediaIntentReceiver`.
- **Monetisation:** `help.PayHelper` (Play Billing: SKUs `soul_remove_ads`,
  `soul_donate_1/2/3`, legacy `soul_donation_1/2`; `soul_remove_ads` ownership →
  premium state; consumes donations). Ads: `view.MyAdNative` (native ads) +
  `DialogAdNative`, AdMob app-id in manifest meta-data. Quiz-for-premium:
  `DialogPayQuiz` (in 1.4.86 naming; 1.4.13 has the same `SettingPay` surface).
- **Backup:** local save/load (`DialogBackupSave/Load`, `SettingBackup`) **and
  Google Drive**: `gdrive.GdriveManager` (Drive API `files().create` with
  resumable `MediaHttpUploader`, `files().delete`, folder-id cache in
  `DataGdrive`), `DialogListGdrive` picker.
- **Translate/OCR/TTS:** translate via hidden-WebView tasks (`MainTransLocale/
  News/Text/Ocr`, `WebTransControl/OcrCtrl`, `DbBookTrans`, `DbRecentLang`);
  OCR via ML Kit (`ocr.OcrDetector`, 3,061 instr — full-screen detection overlay;
  manifest deps `ocr,ocr_chinese,ocr_devanagari,ocr_japanese,ocr_korean`);
  TTS via `android.speech.tts.TextToSpeech` in `DialogSetTts`/`DialogViewRead`.
- **Barcode:** `BarcodeActivity` = **legacy GMS Vision** `CameraSource +
  BarcodeDetector` on a `SurfaceView` (not ML Kit scanner UI), plus gallery-image
  path (`a0` result 9 → Glide load → detect), result returned as `EXTRA_PATH`.
- **Media/library:** `DbAlbum/DbCmp/DbPdf` scan MediaStore into album/comic/PDF
  indexes; `ImageViewActivity` (ZIP), `ImageViewPdf` (PDF), `EditorActivity`
  (image edit, `EDIT image/*`), `compress.CompressUtil*` (zip4j compression +
  `PdfRenderer` page rendering), `VideoActivity` (104 methods, PiP + WebView
  assist via `WebAppInterface.onYouLoaded/onYouPaused` + Cast listener),
  `MainMusicActivity` (`VIEW audio/*`), `MainTxtView` (`VIEW text/*`).
- **Widgets/shortcuts:** Book/Search providers ×2, `WidgetSearchActivity`,
  launcher shortcuts `ACTION_TAB_NORMAL/SECRET` → `WebShortTab`
  (verified present), FileProvider authority `…fileprovider` (`MainUtil.D3`).

## 9. Native libraries (this build ships all 4 ABIs — emulator-friendly)

| Library | arm64 | Role (verified) |
|---|---|---|
| `libjlibtorrent-1.2.19.0.so` | 7.4 MB | libtorrent engine (§5) |
| `libgojni.so` | 6.3 MB | Go: tun2socks + DoH transport (§6) |
| `libglide-webp.so` | 0.5 MB | Glide WebP decode |
| `libmyutil.so` | 39 KB | Injected JS payloads: login-form heuristics (`pass/user/mail` field matching), captcha-iframe removal, touch/scroll fixes |

ELF check: machine type matches ABI folder for all 16 `.so` files
(arm64=183, arm=40, x86=3, x86_64=62) — see integrity JSON.

## 10. Integrity verification — “does everything work nicely?”

Automated (static) — full results in `data/integrity-1.4.13.json`, script
`analysis/verify_1413.py`. Runtime execution is **not** possible in this sandbox
(no Android emulator/device, no JDK/emulator images on allowed hosts), so
“works” is verified structurally:

- ✅ **33 / 34 checks pass.** DEX Adler-32 + SHA-1 signatures verify for all
  3 DEX; file-size fields exact; 35,646 classes parsed.
- ✅ All **115** manifest-declared components (80 activities, 16 services,
  15 receivers, 4 providers) **resolve to real classes in the DEX** — zero missing.
- ✅ Application (`MainApp`), LAUNCHER (`WebViewActivity` — MAIN+LAUNCHER pair),
  shortcuts target (`WebShortTab`) all resolve; all 12 `R$*` classes present.
- ✅ Resources complete: launcher icons in all 5 densities + adaptive-icon XML,
  `network_security_config`, `file_paths`, legal notices (privacy 4,677 B,
  ToS 3,876 B) present, 391 layout XMLs (incl. library layouts).
- ✅ Native libs: identical 4-lib set in all 4 ABIs, ELF machines correct.
- ✅ Permission↔API pairing: billing, biometric, wallpaper, notifications,
  query-packages, install-packages, location (geolocation prompt), mic
  (permission-request path) all declared **and** used; camera declared and used
  via the GMS-Vision barcode delegate (no direct Soul camera calls — expected).
- ⚠️ **1 expected absence (not a defect):** `assets/PublicSuffixDatabase.list`
  is *not* shipped in 1.4.13 (it appears in 1.4.86+). Cookie/public-suffix
  behaviour therefore relies on WebView/Chromium defaults in this build.
- Known posture notes carried over from the general audit still apply to this
  build: cleartext HTTP permitted, user CAs trusted, broad FileProvider paths,
  Auto Backup includes `DbBookPass.db`. Nothing here blocks installation/launch.

**Verdict:** the APKMirror 1.4.13 bundle is a coherent, complete, installable
APK — every declared entry point, resource and native library it references is
present and consistent. Behavioural claims above are traced to decompiled code,
not just strings. On-device smoke-testing (cold start, tab open, download,
VPN connect) still needs a real phone/emulator — steps: install APK → open a
page → long-press a video → Download → check `MainListDown` panel; Settings →
VPN → pick a preset → verify foreground notification `vpn_active`.

## 11. Erratum vs. the general audit (`reports/SOUL_BROWSER_AUDIT.md`)

§4 of that report described the VPN generically as TUN→SOCKS5 from native-lib
strings. The 1.4.13 code (§6 above) proves the mechanism is **DNS-over-HTTPS**
(18 presets + custom DoH URL/IPs → `connectIntraTunnel(…, "10.111.222.3:53", …)`).
The older report has been annotated accordingly. Everything else in the general
audit (adblock, userscripts, torrent, cast, data layer) is confirmed by this
deeper pass, with the additions above (GDrive backup, `DownParse*` fleet,
`WebNestView`/`MainDownSvcOld+New` split, legacy GMS-Vision barcode).
