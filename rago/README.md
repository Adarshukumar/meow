# RAGO Browser v1.0.0

A deep, fast browser app — **an original implementation inspired by Soul Browser's
feature set** (audited in [`../reports/`](../reports)). No Soul code, assets, or
branding are included. Everything below is RAGO's own code.

RAGO ships as two builds of the same blueprint:

| Build | Location | What it is |
|---|---|---|
| **Web release (primary, runnable now)** | [`web/`](./web) + [`server.js`](./server.js) | Full browser UI in the browser: tabs, proxy browsing, adblock, userscripts, downloads, torrent streaming, sniffer, reader, translate, TTS, OCR/QR, cast, DoH, PIN lock, settings, backup. Zero-dependency Node server. |
| **Android source** | [`android/`](./android) | Native Kotlin/WebView shell implementing the same architecture (per-tab WebViews, `window.rago` JS bridge, DownloadManager service, SQLite stores) with seams for the native modules (libtorrent, ML Kit, Cast, DoH tunnel). |

## Run the web release

Requires **Node.js ≥ 18** (no `npm install` needed for the server itself):

```bash
cd rago
node server.js            # http://localhost:3001
# options:
RAGO_PORT=8080 node server.js
RAGO_ALLOW_PRIVATE=1 node server.js   # allow proxying localhost/LAN (dev only)
```

Open <http://localhost:3001>. That's it — the page, its vendor libraries
(WebTorrent, JSZip, jsQR) and the `/api/*` proxy are all served by `server.js`.

> **Why a proxy?** Browsers refuse to frame most sites (`X-Frame-Options`).
> RAGO's personal reading proxy strips framing headers, rewrites links/assets
> to stay in-app, applies adblock and per-site JS-off, and streams media with
> Range support — the same role Soul's WebView plays natively. It runs on
> *your* machine; private/loopback targets are refused unless
> `RAGO_ALLOW_PRIVATE=1`. Don't expose it publicly without authentication.

### Rebuilding the vendor bundles (optional)

```bash
npm install            # dev-time only (esbuild + libs)
npm run build:vendor   # rewrites web/vendor/*.min.js
```

## Feature map (Soul → RAGO)

| Soul feature (from the 1.4.13 deep audit) | RAGO web | RAGO Android |
|---|---|---|
| Tabs, tab switcher, secret tabs, restore | ✅ cards, pin via right-click, secret isolation | ✅ per-tab WebViews |
| WebView engine settings (JS, popups, UA, zoom) | ✅ per-site 🔒 settings | ✅ `WebSettings` |
| JS bridge (capture HTML/media/passwords…) | ✅ `window.rago` + GM_ APIs | ✅ `window.rago` bridge |
| Adblock (WebClean + filter subscriptions) | ✅ proxy host-blocking + cosmetic CSS + EasyList/EasyPrivacy/uBlock import | ✅ cosmetic injection seam |
| Download engine + sniff prompts | ✅ streamed progress, queue, retry | ✅ DownloadManager + service |
| Media sniffer (video/audio/images) | ✅ DOM scan + player modal | ✅ injected scan → bridge |
| Torrent streaming (libtorrent) | ✅ WebTorrent/MSE + save | 🧩 jlibtorrent seam |
| DoH "VPN" (18 presets/custom) | ✅ live `/api/doh` test + presets | 🧩 resolver seam |
| Userscripts + GM_* | ✅ editor, @match, GM_get/set/xmlhttpRequest | 🧩 same shim seam |
| Reader / translate / TTS | ✅ all three | 🧩 injected scripts |
| OCR + QR/barcode | ✅ Tesseract.js + jsQR + camera | 🧩 ML Kit seam (`ScanActivity`) |
| Chromecast | ✅ Cast sender SDK (Chrome/Edge) | 🧩 Cast framework seam |
| Picture viewer/editor | ✅ rotate/brightness/contrast/sepia/compress-save | 🧩 viewer seam |
| Music/PDF/ZIP-comic/text/EPUB readers | ✅ in-app readers | 🧩 |
| Pattern/PIN/password/biometric lock | ✅ PIN pad + WebAuthn attempt | 🧩 BiometricPrompt seam |
| Password vault + autofill | ✅ local vault (see caveat) | ✅ `RagoDb` |
| Bookmarks/folders/history/widgets/home news | ✅ + light/dark widgets | ✅ (home surface seam) |
| Backup / Google Drive | ✅ JSON export/import; Drive steps (OAuth) | 🧩 |
| 37-group settings tree (Soul-style) | ✅ every switch wired | 🧩 same pref keys |

✅ implemented · 🧩 documented seam in the Android source

## Architecture (web)

```
rago/
  server.js          Zero-dep Node server: static web/ + /api/proxy (rewrite,
                     adblock, JS-off, Range), /api/fetch, /api/rss, /api/doh,
                     /api/adblock (host blocklist), SSRF guard.
  web/
    index.html       App shell: rail, toolbar, home, panels, settings, modals
    styles.css       Design system (ink + violet→cyan, light/dark/black,
                     spring panel transitions, reduced-motion support)
    app.js           Core: settings store, IndexedDB (DbBook*-style stores),
                     tabs, proxy navigation, home/widgets/news, panels
    features.js      Features: downloads, WebTorrent streaming, sniffer,
                     reader, translate, TTS, userscripts + GM shim, scan/OCR,
                     PIN lock, cast, image viewer, 37-group settings UI
    vendor/          webtorrent.min.js · jszip.min.js · jsQR.min.js
  android/           Kotlin/WebView source (see android/README.md)
```

## Security notes (honest ones)

- The proxy is a **personal/demo proxy**: loopback/LAN targets are blocked by
  default (`RAGO_ALLOW_PRIVATE=1` lifts it for local dev). Put auth in front
  before exposing it.
- The password vault stores entries **unencrypted in IndexedDB** (clearly
  labeled in-app). Use a dedicated password manager for anything precious;
  the Android build sets `allowBackup="false"` so its DB is never auto-uploaded.
- Userscripts run with page privileges — RAGO warns about this in the scripts
  panel and keeps them out of secret tabs unless you opt in.
- Google Drive backup needs **your own OAuth client** (browser rules); RAGO
  shows the real steps instead of a fake button.

## Release

See [`RELEASE_NOTES.md`](./RELEASE_NOTES.md) and the GitHub release `v1.0.0`
(`rago-v1.0.0-web.zip`, plus the Android source tree in the repo).
