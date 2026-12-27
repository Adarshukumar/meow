# meow — Soul Browser APKs + audit

This branch (`arena/49bb4f64-meow`) contains **only the Soul Browser app**: the three APKs
as received, plus a full static-analysis report of their UI, features, data layer and internals.

| File | What it is |
|---|---|
| `com.mycompany.app.soulbrowser_1.4.13-…apkmirror.com.apk` | v1.4.13 — Google bundle-signed (Play source-stamp present) |
| `Soul Browser v1.4.86 (Premium).apk` | v1.4.86 — **re-signed by TRUMods** (third-party mod) |
| `Soul Browser v1.6.45 Modded by Getmodpc.net.apk` | v1.6.45 — **re-signed by GETMODPC + packed** (third-party mod) |

## 📋 Read the report

- **Visual viewer:** open `reports/index.html` (icons, feature map, comparison, data model)
- **Full audit:** `reports/SOUL_BROWSER_AUDIT.md` — UI screen map, architecture (WebView +
  JS-bridge sniffing, adblock, userscripts, torrent, Go-tun2socks VPN, Cast, OCR/TTS),
  SQLite data layer, permissions, security notes, version diffs, and the REA cross-check
- **Raw evidence:** `reports/data/` (per-APK JSON, decoded resource strings, class inventories,
  REA signature evidence bundles in `reports/data/rea/`)
- **Reproduce:** `python3 analysis/analyze_apks.py` (pure Python — no Android SDK/JDK needed)

> ⚠️ The 1.4.86/1.6.45 builds are third-party re-signs, not SoulSoft-signed. Prefer the
> official Soul Browser from Google Play for daily use; see audit §2/§7.

## 🔬 1.4.13 APKMirror build — deep code extraction
`reports/deep-1413/DEEP_DIVE_1413.md` + extracted code (`java-all/` 652 Java files,
`soul-smali-1.4.13.zip` all 7,436 Soul classes, behavior index, integrity checks 33/34 ✅).
