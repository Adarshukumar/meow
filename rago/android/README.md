# RAGO for Android (source)

Native counterpart of the RAGO web release (`../web` + `../server.js`).
Same feature blueprint as Soul Browser — re-derived from the documented
behavior in `../../reports/deep-1413/DEEP_DIVE_1413.md` — implemented as
original Kotlin code.

## Build

Open this folder in Android Studio (Hedgehog or newer), let Gradle sync
(AGP 8.7.3 / Kotlin 2.0.21, minSdk 24, targetSdk 35), run `:app`.

## Layout

| File | Role |
|---|---|
| `MainActivity.kt` | Toolbar + bottom bar, per-tab WebViews (Soul's WebNestView pattern), `window.rago` bridge, popups→new-tab routing, long-press link/image menu, DownloadListener → DownloadManager, tab restore. |
| `RagoDb.kt` | SQLite stores: bookmarks, folders, history, passwords, downloads, scripts (Soul's DbBook* pattern). Manifest sets `allowBackup="false"`. |
| `RagoApp.kt` | Process init (Soul's MainApp role). |
| `ScanActivity.kt` | QR/barcode + OCR (ML Kit seam, camera permission flow). |
| `Activities.kt` | Bookmarks / History / Scripts / Settings panel activities. |
| `DownloadService.kt` | Foreground data-sync service shell (Soul's MainDownSvc pattern). |
| `res/` | Toolbar/bottom-bar layout, browser menu, Material3 theme, adaptive launcher icon. |

## Native module seams (marked in code)

- **Torrent streaming** — FrostWire `jlibtorrent` (already used by Soul):
  `openTorrent()` in `MainActivity`; stream via peer/engine callbacks to a
  MediaPlayer surface, the native twin of the web build's WebTorrent/MSE.
- **DoH "VPN"** — Soul tunnels DNS via Go (`libgojni`); RAGO can use the
  same gomobile approach or OkHttp `DnsOverHttps` with the 18 presets.
- **Userscripts** — inject the same GM shim the web build uses
  (`GM_xmlhttpRequest` routed through OkHttp here).
- **OCR/QR** — ML Kit (`barcode-scanning`, `text-recognition`).
- **Cast** — `play-services-cast-framework`.
- **Lock** — `BiometricPrompt` + PIN, mirroring the web PIN pad.

Dependencies for those are present but commented in `app/build.gradle.kts`
so the shell builds standalone first.
