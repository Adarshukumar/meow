# RAGO Browser v1.0.0 — first release

**RAGO** is a deep browser built as an original implementation inspired by
Soul Browser's feature set (see `../reports/` for the audit this was built
from). Two builds ship together: a runnable web release and a native Android
source tree.

## Highlights

- **Browser shell** — side rail + mobile bottom bar, omnibox with history/
  bookmark/web suggestions, loading bar, site bar (adblock badge, Reader,
  Translate, Listen, Videos), secret-tab banner, splash boot transition.
- **Home** — time-aware greeting, quick-access tiles (editable), light + dark
  bookmark/search widgets, live RSS top stories, Continue row.
- **Tabs & secret tabs** — grid/list switcher, pin (right-click a card),
  close-all, reopen-closed (Ctrl+Shift+T), session restore. Secret tabs save
  nothing (no history, no downloads records, no script injection by default).
- **Proxy browsing engine** (`server.js`) — strips framing headers, rewrites
  links/assets to stay in-app, Range-streamed media, per-site JS-off/popup/
  UA/adblock via the 🔒 site panel, SSRF guard for private addresses.
- **Adblock** — host blocklist on the proxy + in-page cosmetic hiding;
  import EasyList / EasyPrivacy / uBlock filters or paste custom hosts.
- **Downloads** — streamed progress through the proxy, queue with
  concurrency limit, cancel/retry, in-app playback. ZIP/CBZ comic reader,
  EPUB/text/PDF handling included.
- **Torrent streaming** — WebTorrent: paste a magnet or add a `.torrent`
  file, stream video/audio while it downloads (MSE with buffered fallback),
  or save files.
- **Media sniffer** — DOM scan for video/audio/images with a floating
  "media found" button; play, download, or open in the image viewer.
- **Reader, Translate, Listen** — distraction-free reader, MyMemory page
  translation (proxied pages), and text-to-speech with rate/pitch/voice.
- **Userscripts** — Tampermonkey-style editor with `@match`/`@include`,
  `GM_getValue/setValue/deleteValue/listValues` and `GM_xmlhttpRequest`,
  import/export, install-from-URL.
- **Scan** — camera QR/barcode (jsQR, offline), image-file decoding,
  OCR via Tesseract.js (one-time engine download).
- **Cast** — Google Cast sender SDK when the browser supports it
  (honest status text otherwise).
- **DoH resolver** — Soul-style DNS-over-HTTPS presets (Cloudflare, Google,
  Quad9, NextDNS, OpenDNS, AdGuard, custom) with a live `/api/doh` test.
- **Lock** — 4-digit PIN pad, optional biometric attempt, lock-on-hide.
- **Settings** — 37 groups in Soul's shape; every switch is wired
  (theme/night schedule, density, accent, gestures, data saver, fonts,
  privacy, security, downloads, media, pictures, music, books, comics,
  text, video, torrent, cast, OCR, QR, TTS, backup, permissions…).
- **Backup** — one JSON export/import for everything; Google Drive steps
  documented (needs your own OAuth client).
- **Android source** (`android/`) — Kotlin/WebView implementation of the
  same blueprint with the native module seams marked.

## Run it

```bash
# Node >= 18, no install needed
node rago/server.js          # http://localhost:3001
```

## Known limits (by design, stated honestly)

- The web release needs its proxy server running alongside (that's how
  framed sites work in a browser tab). Private/LAN targets are refused
  unless `RAGO_ALLOW_PRIVATE=1`.
- Torrent streaming uses public WebRTC trackers; speed depends on peers.
  Files without MSE support buffer fully before playing.
- OCR downloads the Tesseract engine once (~few MB) on first use.
- Cast requires a Cast-capable browser (Chrome/Edge desktop).
- The password vault is a local convenience store (unencrypted, labeled
  in-app) — use a dedicated password manager for critical accounts.
- Android build is source-complete for the shell/features above; native
  modules (libtorrent, ML Kit, Cast framework, DoH tunnel) are seam-marked
  in `android/` ready to wire in Android Studio.

## Install

- **Web:** unzip `rago-v1.0.0-web.zip`, run `node server.js`, open the URL.
  Settings → About → *Install RAGO (PWA)* adds it to your home screen where
  supported.
- **Android:** open `android/` in Android Studio and build `:app`.

— RAGO v1.0.0 · an original implementation inspired by Soul Browser's
feature set; no Soul code or assets included.
