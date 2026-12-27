# RAGO for Android — Kotlin source

Native counterpart of the RAGO web release (`../web` + `../server.js`).
Reimplements Soul Browser's complete feature set and UI structure in
original Kotlin — behavior blueprint from the audit in
`../../reports/deep-1413/DEEP_DIVE_1413.md`, REA evidence for the three
Soul APKs in `../../reports/rago-android/rea/`.

## Get the APK

- **GitHub Release:** https://github.com/Adarshukumar/meow/releases/tag/v1.1.0-android
  (`rago-v1.1.0-android.apk`, debug-signed so it installs directly;
  overwritten by CI with the latest build on every push)
- **CI artifact:** Actions run → `rago-v1.1.0-android-debug-apk`

**v1.1.0 — Bare-aligned front-end:** animated opening splash, left slide-in
tabs drawer (thumbnails/list), adaptive bottom bar (assign any action to any
slot, long-press for secondary, swipe along the bar to switch tabs), settings
regrouped as *Your Browser / Preferences & tools / Rago*, first-run
Quick/Advanced welcome setup, app-icon variants (Light/Dark/Retro), and a
fit-pages-to-width display mode.

## Build it yourself

Needs JDK 17 + Android SDK platform 35. The repo ships **without** a
Gradle wrapper (CI generates one); locally:

```bash
gradle wrapper --gradle-version 8.9 --distribution-type bin   # once
./gradlew :app:assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk
```

`jlibtorrent` comes from FrostWire's own Maven repo
(`https://dl.frostwire.com/maven`, wired in `settings.gradle.kts`) —
it is not on Maven Central. Covers arm64-v8a, armeabi-v7a, x86_64
(x86 32-bit omitted).

## What's inside (Soul parity map)

| Soul surface | RAGO Android |
|---|---|
| `WebViewActivity` + toolbar/bottom bar | `MainActivity` — back/fwd/reload, omnibox w/ history+bookmark+web suggestions, 🔒 site panel, ⭐, cast, tab count, ⋮ menu; site bar (adblock badge, host, Reader/Translate/Listen/Videos chips); bottom bar with configurable buttons |
| `WebNestView` per tab | `WebEngine` — per-tab WebView, per-site JS/UA/adblock overrides, popup→new-tab routing, HTML5 fullscreen, long-press link/image actions |
| Home/start page | `HomeController` — greeting, hero chips, quick-access grid (editable), light/dark bookmark + search widgets, RSS news cards, continue row, pull-to-refresh |
| Tab stack / strip | `TabSession` + `TabSwitcherActivity` — preview cards, secret tabs, pinning, All/Normal/Secret/Pinned filters, grid/list layouts |
| `DbBook*` stores | `RagoDb` — bookmarks+folders, history, passwords, downloads, scripts (SQLite; `allowBackup=false`) |
| `WebClean` / `DbAdsCmd` adblock | `AdBlock` — seed hosts + custom hosts + filter subscriptions, cosmetic filtering JS (`JsInject`) |
| Userscripts + GM APIs | `ScriptEngine` + `ScriptsActivity`/`ScriptEditorActivity` — `@match` globs, GM shim, cross-origin `GM_xmlhttpRequest` proxy, fetch `.user.js` by URL |
| Sniffer / `MainDownSvc` | Page media sniffing (`window.rago` bridge) → Videos sheet → `PlayerActivity` (PiP, speed, aspect-fit) or DownloadManager (`DownloadEngine`, `DownloadsActivity`) |
| libtorrent streaming | `TorrentEngine` (jlibtorrent 2.1.x: `fetchMagnet` → download → status poll) + `TorrentActivity`, files stream into the app torrent folder |
| Reader / Translate / TTS | `ReaderActivity` (paper-styled article + Listen), `TranslateEngine` (MyMemory, in-place page translation), `TtsEngine` |
| DoH "VPN" presets | `DohEngine` — Cloudflare/Google/Quad9/NextDNS/OpenDNS/AdGuard/custom + live JSON-API resolver test |
| Barcode / OCR scanner | `ScanActivity` — CameraX + ML Kit live QR/barcode, image QR decode, on-device OCR, open/copy/read-aloud results |
| Image tools | `ImageViewerActivity` — brightness/contrast, warm filter, rotate, save |
| App lock | `LockActivity` — 4–6 digit PIN (SHA-256), 5-try cooldown, biometric unlock, settings-driven lock-on-leave |
| Backup (GDrive in Soul) | `BackupEngine` — one-file JSON export/import, byte-compatible with the web release |
| Settings (≈37 web groups) | `SettingsCatalog` — 17 categories; every switch/select/slider/text row is wired to a real pref the engines read |

## Honest limitations (v1.0.0)

- **Cast** is a seam (`CastEngine`): dependency-free status + external-handler
  handoff. Full Cast Framework sessions need Google Cast SDK enrollment —
  integration point is documented in `CastEngine.kt`.
- **Password vault is stored unencrypted** in the local SQLite DB (labels in
  Settings say so; exports warn). Manifest sets `allowBackup=false` so it
  never leaves via cloud backup (an audit finding against Soul).
- **DoH** powers the in-app resolver test; normal WebView loads still use
  the OS resolver (true DoH tunneling needs a VPN service — Soul uses a Go
  TUN bridge for this).
- CI APK is **debug-signed** (installable, for testing). For Play/abuse-free
  distribution, sign a release build with your own keystore
  (`assembleRelease` + `signingConfig`).

## Tests

- GitHub Actions compiles the APK on every push
  (`.github/workflows/build-rago-android.yml`) and runs **REA**
  (`rea-agents`) signature inspection on the built APK, publishing the
  evidence JSON to the release.
- REA audits of the original Soul APKs (signatures ×3 + 1.4.13 artifact
  deep-inspection) live in `../../reports/rago-android/rea/`.
