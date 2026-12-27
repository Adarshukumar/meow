# Soul Browser — Full App Audit Report

**Repo:** `Adarshukumar/meow` · **Branch:** `arena/49bb4f64-meow` (dedicated Soul Browser branch)
**Package:** `com.mycompany.app.soulbrowser` · **Vendor (from bundled legal texts):** SoulSoft
**Method:** static analysis only — ZIP/DEX/AndroidManifest/resources.arsc parsing in Python
(`analysis/analyze_apks.py`), OpenSSL certificate reads, **REA** (`rea-agents@7.2.0` via npx)
signature evidence, native-library string analysis. Nothing was executed on a device/emulator.
**How to read the evidence:** every claim below points at a file in `reports/data/`.

---

## 1. TL;DR — what this app is

Soul Browser is a **full-featured third-party Android browser** (Korean developer SoulSoft)
built on the system WebView. It is far more than a Chrome wrapper:

- **Browser core:** multi-tab browsing (`WebViewActivity`, launcher activity), secret/incognito
  tabs, groups, tab thumbnails, home page with wallpaper + dark mode, Google News RSS, optional
  custom start page.
- **Built-in adblocker** with 80+ EasyList-family filter lists + per-site element hiding
  (`DbAdsCmd`: host / element / document rules).
- **Userscripts** (Tampermonkey-style): install/edit `.user.js`, match/include/exclude patterns,
  `@require`/`@resource`, GM-style storage APIs bridged to an injected `android.*` JavaScript API.
- **Download manager + video sniffer:** detects `.mp4/.m3u8/.mpd` streams on pages, background
  downloads via a foreground service, resume playback position.
- **Torrent streaming:** `.torrent`/`magnet:` handling via `libjlibtorrent` (libtorrent 1.2.19),
  stream-while-downloading.
- **Chromecast:** Google Cast (mini + expanded controls) plus local cast helpers.
- **Proxy VPN:** Android `VpnService` TUN → Go `tun2socks` → user-supplied SOCKS proxy server.
- **Privacy lock:** pattern / PIN / password / fingerprint app lock, secret tabs, site-permission
  memory, popup/JavaScript toggles per site.
- **Translate + OCR + TTS:** page translate, image OCR (ML Kit: Latin, Korean, Japanese,
  Chinese, Devanagari), text-to-speech reading, barcode/QR scanning (in 1.4.13 & 1.6.45).
- **Media/library tools:** image viewer/editor, PDF viewer, device photo-album & comic/PDF
  library indexing, video player with PiP + Cast, subtitle sync, music player.
- **Backup/restore** of preferences + 7 databases; home-screen widgets (dark/light).

This repo holds **3 builds of the same app** — see §2 for why that distinction matters a lot.

## 2. The 3 APKs in this repo — which is which

| | v1.4.13 (APKMirror) | v1.4.86 “Premium” | v1.6.45 “Modded by Getmodpc” |
|---|---|---|---|
| File | `com.mycompany.app.soulbrowser_1.4.13-413_…_apkmirror.com.apk` | `Soul Browser v1.4.86 (Premium).apk` | `Soul Browser v1.6.45 Modded by Getmodpc.net.apk` |
| versionCode / name | 413 / 1.4.13 | 486 / 1.4.86 | 645 / 1.6.45 |
| minSdk / targetSdk | 21 / 34 (Android 14) | 24 / 37 | 23 / 36 |
| Size | 37.2 MB | 30.3 MB | 34.5 MB |
| ZIP entries | 3,641 | 3,774 | 3,025 |
| DEX files | 3 (21.1 MB) | 4 (25.8 MB) | 5 (27.3 MB — mostly a packed shell) |
| Total class defs | 35,646 | 41,577 | 39,309 |
| Soul's own classes (`com.mycompany.app.*`, incl. inner classes) | 7,436 (652 top-level) | 8,871 (708 top-level) | 8,962 (718 top-level) |
| Declared activities | 80 | 84 | 80 |
| Native ABIs | arm64-v8a, armeabi-v7a, **x86, x86_64** | arm64-v8a, armeabi-v7a | arm64-v8a, armeabi-v7a |
| Signing (REA + OpenSSL) | v1+v2+v3, Google **BNDLTOOL** cert, **Play source-stamp present** | v1+v2+v3, **`CN=TRUMods`** (re-signed by a third party) | v1+v2+v3, **`O=GETMODPC`** (re-signed by a third party) |
| Extra native libs | — | — | `libjiagu.so`, `libstub.so`, `libyrf.so`, `libGETMODPC.so` (**packer/obfuscation shell, 360 jiagu**) |
| Permissions delta | baseline (+ AdServices) | + `FOREGROUND_SERVICE_DATA_SYNC`, + `READ_BASIC_PHONE_STATE` | **BILLING, AD_ID, WAKE_LOCK, READ_BASIC_PHONE_STATE removed** (premium/ads stripped by mod) |
| SHA-256 | `8e44150e…951f` | `c54ed706…0707` | `014a5252…41b` (full hashes in `reports/data/summary.json`) |

**Verdict:** only the APKMirror 1.4.13 bundle carries Google Play distribution evidence
(source stamp + bundletool signing). The 1.4.86 “Premium” and 1.6.45 “Modded” builds were
**modified and re-signed by third parties** (TRUMods / GETMODPC). They will install and the
premium checks are evidently patched out (1.6.45 even drops the BILLING/AD_ID permissions),
but *any* code change could be hidden in them — especially 1.6.45, whose real code sits behind
a packer (`libjiagu`/`libstub`). For daily use, install the official Soul Browser from Google
Play. This branch keeps all three APKs untouched at the repo root, exactly as received.

Signatures are internally consistent (v1/v2/v3 agree, REA `schemes_agree_on_signer: true`) —
that proves the files are coherent packages, **not** that the signers are trustworthy
(REA evidence: `reports/data/rea/*.signature.evidence.json`).

## 3. App UI — what the user sees, screen by screen

**Launcher icon:** white circle with a red angular “S” bolt (`reports/assets/ic_launcher_xxxhdpi.png`,
192×192; splash foreground in `reports/assets/ic_splash_foreground.png`). Splash screen via
AndroidX SplashScreen (`ic_splash_*`, night variant included).

**Important UI fact:** almost all Soul screens are built **programmatically in code**
(Kotlin/Java views), not XML layouts. Of 111 `res/layout*` files in 1.4.86, Soul's own are only
the home-screen widgets, the media-player notification and library Cast layouts. Everything else
is builder code — this is why the app has 8,800+ of its own classes but so few layout XMLs.
Evidence: `reports/data/*1_4_86*.json → layouts`.

### Screen map (from AndroidManifest component inventory)

| Area | Activities | What the user gets |
|---|---|---|
| **Main browser shell** | `web.WebViewActivity` (**LAUNCHER**, PiP-capable), `web.WebLauncher` (default-browser: `VIEW http/https`, `WEB_SEARCH`, `SEND text/plain`), `web.WebShortcut`, `web.WebShortTab` | Address bar + WebView tabs, long-press menus, bottom toolbars (fully configurable — see `Setting*`), normal + **secret tabs** from launcher shortcuts (`res/xml/shortcuts.xml`: `shortcut_tab_normal`, `shortcut_tab_secret`) |
| **Start-up gates** | `main.MainLauncher`, `main.MainPermission`, `main.MainSwitchBlack` (black-theme switch), root Application `main.MainApp` | Splash → permission priming → browser; optional black/dark UI theme |
| **Home page** | inside `WebViewActivity` + `SettingHome` | Wallpaper background image, dark-mode home, frequently-visited/quick tiles (`DbBookQuick`, `DbBookWeb`), Google News RSS (`news.google.com/rss`) |
| **List panels** | `main.list.MainList*`: Agent, Album, Cast, Down, Image, Memo, Search | Slide-in panels: user-agent profiles, photo albums, cast devices, **downloads**, saved images, memos/notes, in-page search |
| **Settings (42 screens)** | `setting.Setting*`: Main, General, Advanced, Web, Tab, Home, Layout, Display, Land (landscape), Font, Gesture, Swipe, HandArea (one-hand reach), Sense, Menu, Quick, Float (floating button), Image, ImageTap, Video, VideoTap, VideoSub, Media, Down (downloads), Cast, Trans (translate), Tts, Vpn, Adblock via dialogs, Password, PassList, **Pay (premium)**, Backup, Clean (clear data), Memory, Privacy, Secure, Secret, Site (per-site), Custom, News, Info/Legal/License | The browser is *extremely* configurable: toolbars, gestures, swipe actions, floating button, fonts, image/video tap behavior, landscape UI, per-site settings… |
| **Lock screens** | `lock.PatternActivity`, `lock.PinActivity`, `lock.PassActivity`, `lock.FingerActivity` (BiometricPrompt) | App-lock on launch / secret-tab lock |
| **Media** | `video.VideoActivity` (PiP, `VIEW video/*`), `main.MainMusicActivity` (`VIEW audio/*`), `image.ImageViewActivity` (ZIP/CBZ comic viewer!), `image.ImageViewPdf`, `main.image.MainImagePreview/Cropper/Wallpaper/Quick`, `editor.EditorActivity` (`EDIT image/*` — image editor), `main.MainTxtView` (`VIEW text/plain, text/xml, xhtml`) | Built-in players/viewers; Soul can open audio, video, images, ZIP comics, PDFs, text files |
| **Torrent** | `main.MainTorrentLauncher` (`VIEW application/x-bittorrent`), `torrent.TorrentStream` | Open `.torrent` files → stream or download |
| **Barcode** | `barcode.BarcodeActivity` (1.4.13 & 1.6.45 only) | QR/barcode scanner (ML Kit barcode UI) |
| **Widgets** | `widget.WidgetBookProvider{Light,Dark}`, `widget.WidgetSearchProvider{Light,Dark}`, `widget.WidgetSearchActivity` | Home-screen bookmark list + search box widgets, light & dark |

### Feature dialogs (2,842 dialog-package classes in 1.4.86 — the app's UI really lives here)

Named evidence examples: `DialogSetAdblock` (filter lists), `DialogSetVpn`/`DialogEditVpn`,
`DialogEditScript`/`DialogUpdateScript` (userscript editor with its own WebView),
`DialogSetTrans`/`DialogTransLang`/`DialogSetImgTrans` + `DialogOcrLoad` (translate/OCR),
`DialogSetTts`/`DialogSetUseTts`, `DialogCast`/`DialogCastGuide`, `DialogBackupSave`/`DialogBackupLoad`,
`DialogPayQuiz` (earn premium by quiz — rewarded premium), `DialogBlockImage`/`DialogBlockLink`
(block page elements/links), `DialogAllowPopup`, `DialogAdNative`.

## 4. How it works internally (architecture)

```
Launch ─► MainApp ─► WebViewActivity (LAUNCHER)
            │            ├─ System WebView (Chromium) + androidx.webkit 1.18
            │            ├─ tab state persisted (DbBookTab2/3, DbTabState, DbTabThumb)
            │            ├─ injected JS (libmyutil.so + DEX snippets) ─► android.* JS bridge
            │            │     ├─ video sniffing (.mp4/.m3u8/.mpd, YouTube/Reddit special cases)
            │            │     ├─ comic/image detection, long-press, slide & theme detection
            │            │     └─ userscript GM APIs (onUsGetValue / SetValue / GetResource…)
            │            ├─ adblock: host/elem/doc rules (DbAdsCmd) + EasyList subscriptions
            │            ├─ userscripts per URL pattern (DbBookScript_* tables)
            │            ├─ downloads ─► MainDownSvc (foreground, dataSync) + notification group
            │            ├─ torrent stream ─► libjlibtorrent ─► local playback / Cast / save
            │            ├─ Cast ─► Google Cast framework (CastOptionsProvider)
            │            └─ VPN ─► VpnSvc (VpnService TUN) ─► libgojni.so (Go tun2socks) ─► your SOCKS server
Pages ─► translate (Google Translate web), OCR (ML Kit text), TTS (Android TextToSpeech)
Data ─► SQLite per-feature DBs (room/code) + SharedPreferences/DataStore prefs + files/cache
Monetisation ─► AdMob (banner/native/interstitial/rewarded) + Play Billing 9.1.0 premium (SettingPay)
```

Key implementation details, all evidenced:

- **WebView engine:** system Chromium WebView; Safe Browsing on, WebView metrics opted out
  (manifest meta-data). Custom user-agent strings default to Chrome 131 with a `Soul/4.0`
  token, plus selectable desktop/iOS/Samsung profiles (`Mozilla/5.0 … SM-S24 …`, Mac, iPhone…).
- **JS injection brain:** `libmyutil.so` (39 KB, arm64) is mostly JavaScript payloads injected
  into pages: login-form detection (username/password heuristics), captcha-iframe removal,
  Instagram/SNS detection (`android.onSnsDet`, `android.onFansDet`), fullscreen-touch fixes.
  DEX strings add page-scrapers that report rendered HTML back to Java
  (`onDocHtml/onLoadHtml/onViewHtml`) for video-extraction and reader/comic detection —
  e.g. it specifically recognises YouTube (`iframe#ytplayer`, player controls), Reddit
  (`shreddit-player`) and detects `<video>` elements to offer download/PiP/Cast.
- **Adblock:** subscribes to ~35 EasyList mirrors (EasyList, EasyPrivacy, Fanboy annoyance/
  social/cookie lists, country lists incl. IndianList/KoreanList, `pgl.yoyo.org` server list,
  anti-coin-miner, etc. — full URL list in the per-APK JSON `urls`). Custom element-hiding
  rules stored in `DbAdsCmd_table (_host, _ele, _doc)`.
- **Userscripts:** full metadata model in SQLite — `DbBookScript_table_{include,exclude,match,
  require,resource,value}` (Tampermonkey schema). Editor dialog hosts a WebView with
  `LocalWebViewClient`/`LocalChromeClient` + `WebAppInterface`. Runtime exposes GM-style APIs
  through the JS bridge (`onUsGetValue`, `onUsSetValue`, `onUsDeleteValue`,
  `onUsGetResourceText/URL`, `onUsOpenInTab`, `onUsSetClipboard`, `onUsLog`).
- **Downloads:** `MainDownSvc` foreground service (`foregroundServiceType=dataSync` in 1.4.86),
  notification group `NOTI_GROUP_DOWN`, actions pause/cancel/retry/delete/complete.
  A `curl` helper package also exists (`com.mycompany.app.curl`, 9 classes).
- **Torrent:** FrostWire *jlibtorrent* Java bindings (531 classes) over
  `libjlibtorrent-1.2.19.0.so` (7.4 MB arm64). Soul classes: `Torrent`,
  `TorrentStream` (+ listeners), `TorrentUtil`. Handles `.torrent` files; streaming while
  downloading is the point (alert listeners for DHT/torrent-added).
- **VPN:** `vpn.VpnSvc` extends `VpnService` (permission `BIND_VPN_SERVICE`, notification
  group `NOTI_GROUP_VPN`). Packets go to **`libgojni.so`, a Go binary** containing
  `github.com/eycorsican/go-tun2socks` v1.16.11 (build paths `C:/Users/User/go/pkg/mod/…`
  embedded) — i.e. a **TUN→SOCKS5 tunnel**: you enter your own proxy server
  (`DialogSetVpn`/`SettingVpn`, fields `mVpnServer/mVpnUrl/mVpnMode/mVpnIps`), Soul routes
  device traffic there. It is *not* a built-in commercial VPN service and has no bundled
  server list. DNS-over-HTTPS query support strings also present (`proxybackend_DoHQueryToken`).
- **Cast:** Google Cast framework (`CastOptionsProvider`, `ExpandedControlsActivity`,
  mini-controller layouts) + `CastServer`/`CastLocal` helpers and `setting/CastActivity`.
- **Translate/OCR/TTS:** page translation via Google Translate webviews (recent-language
  tracking `DbRecentLang`, `DbBookTrans`); OCR via ML Kit Text Recognition v2 —
  manifest dependency string: `barcode_ui, ocr, ocr_chinese, ocr_devanagari, ocr_japanese,
  ocr_korean`; TTS via Android `TextToSpeech` with injected click-to-read JS
  (`document.addEventListener('click',myTts)`).
- **Image/comic library:** `DbAlbum`/`DbCmp`/`DbPdf` scan the device media store into
  album/comic(ZIP)/PDF indexes with thumbnails — that powers the album panel and
  comic/PDF viewers. `EditorActivity` + `main.image.MainImageCropper` = sticker/crop editor.

### Native libraries (1.4.86, arm64)

| Library | Size | Role |
|---|---|---|
| `libgojni.so` | 6.9 MB | Go runtime: tun2socks VPN core (SOCKS5 + DoH) |
| `libjlibtorrent-1.2.19.0.so` | 7.4 MB | libtorrent BitTorrent engine (torrent streaming) |
| `libglide-webp.so` | 0.4 MB | Glide WebP image decoding |
| `libmyutil.so` | 39 KB | Injected-JS payloads (page detection/autofill helpers) |

1.6.45 additionally ships `libjiagu.so`/`libstub.so`/`libyrf.so`/`libGETMODPC.so` — the
360 “jiagu” packer that decrypts the real DEX at runtime. Its Java code is therefore
deliberately opaque to static tools.

### Main libraries (1.4.86 META-INF versions)

AndroidX Core 1.17, AppCompat 1.8, Material 1.14, WebKit 1.18, Browser 1.10 (Custom Tabs),
Room 2.2.5, WorkManager 2.7.0, Biometric 1.1, SplashScreen 1.2, Emoji2 1.3, MediaRouter 1.9b,
Glide/WebP, OkHttp (startup initializer), Kotlinx Coroutines 1.9, Google Play Billing 9.1.0,
ML Kit Vision (text + barcode), Google Cast, Firebase-component plumbing **via the Ads/MLKit
SDKs only** — there is no `google-services.json`, so no first-party Firebase Analytics app config.

## 5. Data layer — where everything is stored on the phone

Every feature gets its **own SQLite file** named `DbBook*.db` (created via raw `CREATE TABLE`
SQL in DEX; full DDL in per-APK JSON `create_tables`). Auto-backup rules confirm the file names.

| Group | Tables (1.4.86) | Stores |
|---|---|---|
| Bookmarks/home | `DbBookWeb`, `DbBookQuick`, `DbBookHistory` (+`_secret`), `DbBookIcon` (favicon BLOBs), `DbBookRecent`, `DbBookMemo` | bookmark tree, quick tiles, history (+visit counts), favicons, recent, memos |
| Tabs/session | `DbBookTab2` (tab groups w/ colour), `DbBookTab3`, `DbTabState`, `DbTabThumb` (BLOB thumbnails), `DbBookPage` | open tabs, groups, scroll/state restore, tab snapshots |
| Privacy | `DbBookPass` (**user/pass fields per site**), `DbBookPms` (site permissions allow/block), `DbBookPop` (popup policy), `DbBookBlock` (blocked images), `DbBookJava`/`DbBookOver` (JS/override prefs), `DbBookFilter`/`DbBookAds` | saved logins, per-site permissions, image blocker, ad entries |
| Scripts | `DbBookScript_table_*` (6 tables), `DbBookUser` | userscripts + their GM storage |
| Search/i18n | `DbBookSearch` (custom search engines, colour+icon), `DbBookAgent` (user-agent profiles), `DbBookLocale`, `DbRecentLang` | search engines, UA profiles, languages |
| Media/files | `DbAlbum`, `DbCmp`, `DbPdf`, `DbBookAlbum`, `DbBookPdf`, `DbBookCmp`, `DbBookSub` (subtitles), `DbBookVpos` (video positions), `DbBookTmem` | device media/comic/PDF indexes, subtitle sync, resume-anywhere video |
| Misc | `DbBookPay` (premium purchases), `DbBookTrans`, `DbBookGesture`, `DbBookLink`, `DbAdsCmd` (element-hiding rules), `DbBookHistory` | payments, translation, gestures, block rules |

Preferences: SharedPreferences (`pref` package) + Jetpack DataStore on the classpath.
Backup (`res/xml/backup_rules_11/12.xml`) includes only 7 DBs in Android Auto Backup:
`DbBookPay, DbBookPass, DbBookQuick, DbBookWeb, DbBookTab3, DbBookHistory, DbBookIcon`
— note **DbBookPass (saved passwords) is in the cloud-backup set**; on Android 12+ the rule
sets `disableIfNoEncryptionCapabilities=true`, which mitigates this on devices without
lock-screen encryption.

## 6. Permissions — what it asks for and why

Full lists in `reports/data/summary.json`. Highlights (1.4.86, 25 entries):

- **Core:** INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, CHANGE_WIFI_STATE, WAKE_LOCK.
- **Sensitive:** ACCESS_FINE/COARSE_LOCATION (WebRTC/geolocation sites), CAMERA + RECORD_AUDIO
  (getUserMedia, voice search, barcode), READ_EXTERNAL_STORAGE (≤API32 only),
  `READ_BASIC_PHONE_STATE` (1.4.86 only), `QUERY_ALL_PACKAGES` (Play-sensitive: enumerates
  installed apps — likely for “open in app”/share targets), `REQUEST_INSTALL_PACKAGES`
  (installing downloaded APKs — Soul can act as an APK installer).
- **Android 13+:** POST_NOTIFICATIONS, FOREGROUND_SERVICE{,_DATA_SYNC,_SYSTEM_EXEMPTED}
  (downloads/VPN), SET_WALLPAPER (home-page wallpaper), INSTALL_SHORTCUT (launcher shortcuts).
- **Payments/ads:** `com.android.vending.BILLING`, `AD_ID` — both **removed in the 1.6.45 mod**.
- **App lock:** USE_BIOMETRIC / USE_FINGERPRINT.

Declared hardware features: camera, camera.autofocus, microphone, wifi.

## 7. Security & privacy notes (evidence-based)

**Positive:** Safe Browsing enabled; WebView metrics opt-out; app-lock incl. biometrics;
secret-tab isolation flag in storage; ML Kit OCR is on-device; no `google-services.json`
(no first-party Firebase Analytics collection wired in the APK).

**Concerns:**
1. **Re-signed mods (§2):** TRUMods/GETMODPC builds are not SoulSoft-signed; 1.6.45 is packed,
   so its runtime behaviour cannot be fully audited statically. *Highest-risk items in repo.*
2. **Cleartext HTTP permitted** (`network_security_config.xml: cleartextTrafficPermitted=true`)
   and **user-installed CA certificates trusted** — convenient for devs, weaker default posture.
3. **Over-broad FileProvider:** `res/xml/file_paths.xml` exposes `root-path "."` (entire device
   root) plus files/cache/external — aggressive sharing surface.
4. **Auto Backup includes saved passwords** (`DbBookPass.db`) and full history/tabs (see §5).
5. **Heavy page-JS injection** (§4): the browser reads page HTML, detects login forms, YouTube/
   Reddit embeds and scrapes media URLs. Functional for a power browser, but it means Soul's
   JS runs on every page you visit — another reason to prefer the official build.
6. **QUERy_ALL_PACKAGES + REQUEST_INSTALL_PACKAGES** are high-sensitivity permissions;
   combined with the modded builds this deserves a second look before installing on a main phone.
7. Exported attack surface is mostly intentional (default-browser intents), but note
   `WebViewActivity` accepts `file://` + `*/*` + `.mht/.mhtml` VIEW intents BROWSABLE-wide.

## 8. Version evolution 1.4.13 → 1.4.86 → 1.6.45

- **1.4.13 → 1.4.86:** `BarcodeActivity` removed; `MainSwitchBlack` (black UI) and
  `MainImageQuick` added; download service rewritten (`MainDownSvcNew/Old` → `MainDownSvc`);
  widgets split into Light/Dark service pair; big growth in `dialog` (+525 classes),
  `view` (+255), `web` (+295 incl. new `wview` package +98) — the injected-JS/media-sniffing
  layer largely arrives here. Target SDK 34 → 37. Permissions: AdServices trio dropped,
  `READ_BASIC_PHONE_STATE` added.
- **1.4.86 → 1.6.45 (mod):** `BarcodeActivity` back (+16 barcode classes — likely upstream
  re-added QR scan or modder diff); BILLING/AD_ID/WAKE_LOCK stripped; DEX layout changes to
  a small shell + packed payload; versionCode floats to 645. Treat diffs here as
  **modder diffs, not upstream changelog**.

## 9. REA (`morluto/rea`) — what was run, what is blocked

Per your link, REA (Reverse Engineer Anything, npm `rea-agents`) was used for cross-checks:

- ✅ Installed/ran headless from `/tmp` (temp Node 22.23.4 — sandbox Node 22.22.3 is below
  REA's `>=22.23.4` engine; evidence in `reports/data/rea/doctor.txt`).
- ✅ `rea inspect-apk-signature` succeeded on all 3 APKs — canonical Evidence JSON in
  `reports/data/rea/*.signature.evidence.json` (signers, schemes v1/v2/v3, fingerprints in §2).
- ✅ `rea inspect-artifact` ran on 1.4.86 (`inspect-artifact-1486.json`).
- ⛔ `rea inspect-android-package` / Android class/method inspection: **capability unavailable —
  `REA_JADX_MCP_JAR is not set`** and this sandbox has no JDK. REA's doctor says Android
  decompile needs the `jadx-headless-mcp` 0.8.0 JAR (SHA-256 given in doctor output) + a full
  JDK; Hopper auto-setup also doesn't support this Debian host. The manifest/package facts REA
  would return were instead extracted directly by `analysis/analyze_apks.py`
  (identical source data: the APKs themselves) and cross-checked against REA's signatures.
- ❌ `rea setup` (MCP/agent-config installer) was **not** run: it rewrites the host agent's
  config and optionally installs native tools — not appropriate inside this sandbox/repo.

**To finish the REA deep-dive on your own PC:**
```bash
npx rea-agents setup            # Node ≥22.23.4 required; keep this outside the project folder
# then, with jadx-headless-mcp JAR + JDK installed and REA_JADX_MCP_JAR set:
rea inspect-android-package "Soul Browser v1.4.86 (Premium).apk"
rea inspect-android-class  "<exact class, e.g. com.mycompany.app.web.WebViewActivity>"
rea decompile-all --help    # export pseudocode of the whole DEX set when a provider matches
```

## 10. Errata / deep-dive follow-up (1.4.13 code extraction)

A full decompilation of the APKMirror 1.4.13 build (`reports/deep-1413/DEEP_DIVE_1413.md`,
652 readable Java files + complete smali zip for all 7,436 Soul classes) refined two points:

- **VPN mechanism:** `VpnAdapter` uses a **DNS-over-HTTPS transport**
  (`Tun2socks.newDoHTransport(serverUrl, serverIps, …)` +
  `connectIntraTunnel(tunFd, "10.111.222.3:53", …)`) with 18 preset providers or a
  custom DoH URL/IPs — not a generic SOCKS5 proxy as §4's shorthand implied.
- **Barcode (1.4.13):** legacy GMS Vision `CameraSource`/`BarcodeDetector`, not
  ML Kit barcode-scanner UI. Newly verified extras: Google Drive backup
  (`GdriveManager`), the `DownParse*` site-parser fleet (M3U8/Reddit/Vimeo/Kakao/
  Dzen/…), and the `MainDownSvcOld` (Service) + `MainDownSvcNew` (JobService) pairing.

## 11. Repo layout on this branch

```
Soul Browser v1.4.86 (Premium).apk                         ← untouched, as received (TRUMods-signed mod)
Soul Browser v1.6.45 Modded by Getmodpc.net.apk            ← untouched, as received (GETMODPC-signed, packed)
com.mycompany.app.soulbrowser_1.4.13-…apkmirror.com.apk    ← untouched, as received (Google bundle-signed)
README.md                                                  ← branch index
reports/
  SOUL_BROWSER_AUDIT.md                                    ← this report
  index.html                                               ← visual viewer (UI/assets/features)
  assets/                                                  ← extracted launcher/splash icons
  data/
    summary.json                                           ← 3-APK comparison table source
    *<version>*.json                                       ← per-APK manifest/components/classes/URLs/tables/layouts
    *.arsc-strings.txt                                     ← all decoded resource strings (UI text, all locales)
    *.dex-strings-soul.txt                                 ← Soul's own class inventory (class → superclass)
    rea/                                                   ← REA Evidence bundles + doctor output
analysis/analyze_apks.py                                   ← reproducible extractor (pure Python, no SDK needed)
```

Rerun anytime with: `python3 analysis/analyze_apks.py`

## 11. Limitations

Static analysis only: no emulator/device run (no Android SDK/JDK in sandbox), so screen
pixels beyond the bundled icons/layouts and runtime behaviour are inferred from components,
class names, DDL, strings and JS payloads — labelled as such above. Method bodies were not
decompiled (needs jadx/JDK, §9); 1.6.45 is packed, so its internals are verified only from
its manifest, signing block, native libs and un-packed shell DEX. “Soul class” counts include
inner/anonymous classes (hence ~8.8k vs ~150 top-level screens).
