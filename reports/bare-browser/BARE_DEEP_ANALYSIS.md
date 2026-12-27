# Bare Browser — deep analysis (base code, creation pipeline, how everything works)

Source studied: https://github.com/BareBrowser/bare-browser (cloned 2026-12-27,
v2.3.0). Method: full repo read — README, all `docs/`, `BUILDING.md`, `builder.sh`,
Dockerfile, tools, filters, VERSION/NOTICE/LICENSE, all 524 patch headers sampled,
and a complete touched-file census across the patch series (1,756 distinct Chromium
files, 3,943 patch file-touches).

## 1. The big correction: Bare is not an app codebase

Bare Browser's repo contains **no application source tree at all**. It is a
**patch series against Chromium itself**:

- **524 patch files** (`patches/0000001.patch` … `0000649.patch`, with documented
  gaps: `0000210` belongs to the Play build which compiles the update check out;
  `0000114`/`0000117` removed code upstream in Chromium 157/158; `0000298–0000323`
  reserved for the 2.1 line; Bare Passwords merged into `0000500/504/506/510/511/512`;
  `0000517` unused)
- Total change vs upstream: **160,780 insertions / 4,861 deletions across 1,887 files**
- Pinned base: **Chromium 159.0.8154.112**, commit `320e043c27115e490236803d38a3bac84239eff5`,
  snapshot platform `AndroidDesktop_arm64`, branch-heads `8154@{#3434}`
- License BSD 3-Clause; NOTICE credits Chromium modifications
- Everything Bare *is* — every feature, every UI screen — lives inside those
  patches (plus one copied binary, §2 step 4). `assets/` holds only marketing
  screenshots/logo (7 MB, no code).

The patches carry no descriptions. They apply with `git apply --index patches/*.patch`
(staged, uncommitted; plain `git apply`, not `git am`, from `0000195` on).

## 2. How Bare creates the app (the whole pipeline)

Builds run **locally in Docker**, never in GitHub CI (their only workflow is a
BareFilter PR waiting-period gate):

1. **Container**: `docker/Dockerfile` — `ubuntu:22.04` amd64 image, user `builder`;
   Chromium checkout + output live in the Docker volume `chromium-android-source`
   (never pushed). Small files cross host↔container via `exchange/`.
   `./builder.sh {build|start|shell|exec|stop|status}` wraps compose.
2. **Fetch Chromium** (hours, ~50 GB): clone depot_tools →
   `fetch --nohooks android` → `git checkout 320e043c…` → `gclient sync -D --force --reset`
   → `install-build-deps.sh --android`.
3. **Apply the series**: `git apply --index /exchange/patches/*.patch` — shell glob
   order is the apply order.
4. **Drop in uBlock Origin**: `uBlockOrigin-1.75.0.crx` (4 MB signed binary, kept out
   of the patches because base64 in a patch would be unreviewable) copied to
   `chrome/browser/resources/bare/ublock_origin.crx`. Without it, packaging fails.
5. **Configure** (`gn gen`): the release `args.gn` is published verbatim in
   `docs/build-from-source.md`. Load-bearing settings:
   - `is_desktop_android = true` — **desktop extensions on Android**
   - `is_official_build = true`, proprietary codecs on (`ffmpeg_branding="Chrome"`)
   - Google services off: `enable_reporting`, `enable_service_discovery`, `enable_mdns`,
     `enable_arcore/cardboard/openxr`, `use_mlkit_for_aicore`, `enable_glic_internal_resources`
   - **`disable_fieldtrial_testing_config = true`** — without it, Chromium's
     `fieldtrial_testing_config.json` overrides code defaults and *several Bare patches
     are silently inert*. This is the single easiest way to build a wrong Bare.
   - `chrome_public_manifest_package = "org.barebrowser"`, version args from `tools/version.py`
6. **Build**: `autoninja -C out/Bare chrome_public_apk` → `ChromePublic.apk`.
   32-bit arm differs in exactly 3 lines (cpu, versionCode, AFDO profile flag).
7. **Version** (`tools/version.py` from root `VERSION` file):
   `versionCode = 800000000 + MAJOR·10⁶ + MINOR·10⁴ + PATCH·10² + BUILD·10 + ABI`
   (arm=0, arm64=5) → 2.3.0 = `802030005` (arm64) / `802030000` (arm). Own
   numbering because Chromium's would collide between Bare releases.
8. **Sign**: `tools/sign-release.sh` with Bare's own RSA-4096 key — the key and its
   password live outside the repo/container (macOS keychain); cert SHA-256
   (`ae:2a:0e:7f:…`) is published per release. Deliberately *not* Chromium's public
   debug keystore (earlier Extend-line releases used it and cannot be updated in place).
9. **Verify reproducibility**: `tools/apk-content-hash.py` hashes every APK entry
   except the signature. Measured: a 6h15m clobber build and a day-history
   incremental build in differently-named dirs produced **identical** hashes
   (`19577669…fb492d48`). Signature is the only non-reproducible part, by design.

**Resource requirements** (from their docs): ≥32 GB RAM VM (16 GB is reliably
OOM-killed), ~100 GB free disk, hours of build time (worse under Rosetta on
Apple Silicon), arm64 device to test. This is why there is no CI build.

## 3. Where the code lives inside Chromium (patch census)

Bare's changes concentrate in the Android UI layer plus **two new packages of
their own Java/C++**:

| Area | Touches | What it means |
|---|---|---|
| `chrome/android/java/…/browser/toolbar/ToolbarManager.java` | 40 | Toolbar behavior — most-patched single file |
| `org.chromium.chrome.browser.bare.*` (new Java) | ~120 | Bare's own UI: `BareWelcomeOverlay` (26), `adaptive/*`, `settings/*`, `translate/BarePageTranslator`, `BareVerticalTabsDrawer`, `BareToolbarActionCatalogue`, `BareUboPanel` |
| `chrome/browser/ui/android/toolbar/…` + `bottombar/…` | ~90 | Adaptive toolbar/bottom-bar infra (`ToolbarPhone`, `BareToolbarPrefs/Defaults`, extensions coordinators) |
| `chrome/browser/bare/` (new C++) | ~103 | Browser-process side: bundled-extension loader, filter subscriber |
| `chrome/browser/preferences/…/ChromePreferenceKeys.java` | 52 | Central registry for dozens of new prefs |
| `chrome/android/java/res/xml/main_preferences.xml` | 18 | Settings information architecture |
| `strings/android_chrome_strings.grd` + 15 locale `bare_translations.xml` | 71+~130 | Full i18n of Bare UI (ar, bn, de, es, fr, hi, id, ja, pl, ms, pt-BR, ru, tr, zh-CN…) |
| `chrome/browser/download/…` | 31 | Download manager + external-handoff rules |
| `third_party/bare_zxing/java/…` | 50 | Bare's fork of ZXing for QR/barcode |
| `third_party/blink/renderer/…` | 52 | Renderer tweaks (JS hardening etc.) |
| `components/password_manager/core/…` | 22 | Bare Passwords integration points |
| `chrome/android/junit/…` | 32 | Unit tests shipped *inside* the patches |
| `chrome/android/{chrome_java_sources,chrome_java_resources}.gni` | 70/54 | GN registries every new file must be added to (e.g. patch `0000196` registers `bare_icon_v5` adaptive icons in `BUILD.gn`) |

Every new file needs GN registration — that bookkeeping is most of the patch bulk.

## 4. Feature systems — how each actually works

**Extensions platform (the headline).** Because the build is
`is_desktop_android`, Chromium's *desktop* extension runtime runs on Android:
install from Chrome Web Store (served the desktop UA at phone width so the store
offers "Add to Chrome", rewrapped as a phone-width list), from `.crx` (Bare offers
to install a `.crx` when its download finishes), or unpacked folders. Toolbar
extension buttons with action popups (`ExtensionsToolbarCoordinatorImpl`,
`ExtensionActionPopup`); pin/unpin to toolbar; management page sized for a phone
showing version + status per extension with **Enabled** and **Allow in Incognito**
switches, Install CRX / Load unpacked / Update all.

**Bundled uBlock Origin 1.75.0.** Ships inside the APK (the copied `.crx`), on by
default; the welcome flow asks about it and declining *removes it with its settings*.
Bare injects a native panel (`BareUboPanel` + `bare_ubo_panel_js.js`) instead of
relying on the extension popup alone. uBO self-updates from its author's CDN
(a `clients2.google.com`-free feed). Safe Browsing is *removed* (`0000077`) —
public Chromium builds never had Google's lookup handler, so the UI lied; Bare
shows no fake protection and instead points uBO at Badware-risks / URLhaus /
Phishing-URL lists (the latter two as Bare-supplied files from `curbengh.github.io`).

**BareFilter.** A tiny uBO list (Reddit, m.facebook, m.youtube, x.com app-push
prompts), on by default, fetched **once a day** from
`raw.githubusercontent.com/BareBrowser/bare-browser/main/filters/BareFilter.txt`;
no built-in copy. Off-switch applies next start and removes the copy. PRs to it
pass a waiting-period gate workflow (base-branch code only, `pull_request_target`).

**Adaptive toolbar system** (`bare/adaptive/`: `AdaptiveBarController`,
`AdaptiveRowController`, `AdaptiveStageView`, `AdaptiveRailView`,
`AdaptiveGestureMachine` + `BareToolbarActionCatalogue`):
- Address bar top **or** bottom (`ToolbarPositionController`); minimal address-bar
  mode (single row: New tab / Tabs / Menu); hide items from the ⋮ menu
- Bottom bar with **per-slot action assignment** (Find in page, Search, Back,
  Forward, tabs drawer…) from a catalogue; **tap-hold secondary actions**
- **Swipe along the bottom/address bar to switch tabs** (gesture machine)
- Settings edit it with a **live toolbar preview** (`BareToolbarPreviewPreference`)

**Tabs.** `BareVerticalTabsDrawer` — a drawer sliding from the left, thumbnails or
list mode; the classic switcher independently chooses grid/list
(`tab-view-setting` screenshot). Swipe gestures complement both.

**Settings IA.** Grouped as **Your Browser / Preferences & tools / Bare**
(`main_preferences.xml` + `BareSettingsLayout`). Your Browser = identity/profile
stuff; Preferences & tools = engine behavior; Bare = Bare-specific (toolbar
customization, icons, update check…). Theme: app-icon picker (Light / Dark /
Retro `bare_icon_v5`), System theme can go true-black, pages can fit phone width
while keeping the chosen UA.

**Incognito lock.** Fingerprint/face **only** (no PIN fallback) before Incognito
unlocks; **wipe Incognito after 1, 3, or 5 failed unlocks** (user-chosen);
screenshots in Incognito allow/block policy.

**Bare Passwords (2.1).** A from-scratch vault, *not* Chromium's password manager:
two files in Bare's profile; passwords + 2FA secrets encrypted with a random
32-byte key wrapped by an Android Keystore key (hosts/usernames/2FA account names
are plaintext in 2.1 — documented honestly). Screen lock required before
fill/show (one check covers 60 s) but the Keystore key is *not* bound to the lock
— code running as Bare/root doesn't need it (documented). "Delete my vault":
lock asked twice → rows deleted → Keystore key destroyed → files+journals
overwritten with random bytes at next restart. Copied secrets cleared from
clipboard after 60 s / session end / screen off. CSV export: lock-gated, warns
plaintext, deliberately does *not* escape spreadsheet formulas (would corrupt
re-import). Patch `0000501` cuts Chromium password-manager phone-home (leaked-password
check, `gstatic.com` rules, Safe Browsing reputation). Android autofill services
still work when Bare Passwords is off (Google's included, only after explicit opt-in).

**Translate.** `BarePageTranslator`: sends page text to a **LibreTranslate-compatible
server the user enters**, confirming each time; Google Translate (Chromium's own)
is a separate choice. Quick-start setup enables it; Advanced setup leaves it off
until enabled.

**Security toggles.** Secure connections, third-party cookie blocking, WebRTC
local-address hiding, hardened JavaScript (Blink-level, 52 touches).

**Network honesty (measured, `docs/network-behaviour.md`).** Component updater
*kept deliberately* (CRLSet, PKI Metadata, CT enforcement from 2.0.4 — reports
nothing to Google, stale log list ⇒ stop checking rather than block); 12
components dropped (`0000082`: Privacy Sandbox set, omnibox suggestion model,
optimization hints, shopping/checkout heuristics, on-device AI strings, dead
Safe Browsing lists); Actor Safety Lists dropped (`0000149`); prediction-model
component unregistered (`0000388`); Widevine preprovisioning left as Chromium
default. Choosing Google as search engine re-enables Google behaviors (suggestions
on focus, preconnect, prewarm prerender, Touch to Search) — documented, not hidden.
Update check: ≤1/day to a GitHub Atom feed with only `User-Agent: Bare/<version>`
(patch `0000210` compiled out of the Play build). Web push: FCM receiver removed
(`0000007`) so Google-routed subscriptions deliver nothing; a user-picked
distributor app (intent-based, `0000176`) gets real delivery instead.

**Media & downloads.** Supported video keeps playing screen-off; save media;
long-press a streamed video → "Download video" dialog naming the file;
external download-manager handoff sends page URL + UA, and **cookies only if the
user allowed it, only to a named app, never via chooser, never from Incognito**;
"open links in apps" setting exists.

**Backups & transfer.** Local encrypted full/automatic backups (settings, engines,
site settings, bookmarks, reading list, extensions, tabs *never Incognito*,
history, sessions/cookies; passwords only in full backups when a screen lock
exists, re-encrypted with the new device's key on restore). Unencrypted "Share my
setup" files. Direct Transfer phone↔phone over Wi-Fi Direct with one-time
certificate + on-screen code comparison; nothing leaves the radios.

**CrashLab.** `bare_diagnostics=true` variant (`org.barebrowser.crashlab`, orange
pulse icon): session log streamed to Downloads as it runs (logcat, Java crashes,
lifecycle, 30 s status lines, device header, previous-session ending on A11+);
URLs truncated to scheme+host before writing; nothing uploaded.

**Build-constraints doc** is the anti-gotcha ledger: XR flags are coupled both
ways (`enable_vr` must stay on for omnibox icons — patch `0000008` guards the call
sites), three flags blocked by single GN asserts, and the reminder that a
non-Google-branded fork *already* sends no metrics/crashes (GRIT endpoint
placeholders) — so Bare patches only what upstream hasn't already withheld.

## 5. What this means for RAGO — the alignment gap

Bare and RAGO differ at the **engine base**, not just UI:

| Layer | Bare | RAGO today | Alignable in WebView? |
|---|---|---|---|
| Engine | Real Chromium 159 (Desktop-Android) | Android WebView | ❌ Needs Chromium build farm: ≥32 GB RAM, ~100 GB disk, hours/build — impossible in this sandbox or GitHub-hosted CI (docs/build-from-source.md) |
| Extensions | Desktop MV2/MV3 CRX/unpacked + bundled uBO 1.75 | Host/cosmetic blocking only | ❌ WebView has no extension APIs; uBO-as-extension cannot run. Closest analogue = stronger in-browser blocking (already have) |
| Tabs | Left slide-in drawer (thumbs/list) + switcher grid/list | Switcher grid/list only | ✅ Add drawer |
| Toolbar | Adaptive bar: catalogue-assigned slots, tap-hold actions, swipe-to-switch, top/bottom address bar, minimal mode, live preview in Settings | Fixed buttons + csv pref | ✅ Upgrade to catalogue + preview + gestures |
| Settings IA | Your Browser / Preferences & tools / Bare | Flat 17 categories | ✅ Regroup + first-run overlay (Quick vs Advanced) setting engine/translate defaults |
| Incognito | Biometric-only lock, wipe after 1/3/5 fails, screenshot policy | Secret tabs, no lock semantics | ✅ Implement all three |
| Passwords | Keystore-wrapped vault, lock-before-reveal (60 s grace), clipboard auto-clear, honest CSV | **Plaintext SQLite** | ✅ Migrate to Keystore AES-GCM + policies |
| Safe Browsing | Removed as fake; uBO badware lists instead | Cosmetic host-word warning | ✅ Remove fake warning; seed URLhaus/Phishing lists via existing subscriptions |
| Search | Google / Google (No AI) / DuckDuckGo (No AI) / custom; Quick=Google, Advanced=DDG | 6 engines + custom | ✅ Add No-AI entries + setup profiles |
| Downloads | Named-app handoff, cookies never from Incognito, long-press video download | DownloadManager + sniff sheet | ✅ Mostly there; add handoff rules + open-links-in-apps |
| Media | Screen-off playback for supported video | Player pauses in background | ✅ Foreground media service |
| Theme | Icon variants, true-black system theme, fit-to-width w/ chosen UA | Night schedule only | ✅ Icon aliases + true-black + fit-width mode |
| Soul extras | — (Bare has none) | Sniffer sheet, userscripts+GM, torrent, DoH test | Keep — hybrid identity: Bare shell + Soul depth |

## 6. Recommended realignment (if adopted)

- **Phase 1 — shell:** left tabs drawer; adaptive bottom bar with action
  catalogue, tap-hold secondaries, swipe-to-switch, Settings live preview;
  settings regroup (Your Browser / Preferences & tools / Rago); first-run
  Quick/Advanced overlay.
- **Phase 2 — privacy core:** Keystore-wrapped password vault migration;
  secret-tab lock (biometric, wipe-after-N, screenshot policy); drop fake
  Safe Browsing, seed honest blocklists; icon variants + true-black; fit-width mode.
- **Phase 3 — polish:** download handoff rules, background-audio continuation,
  open-links-in-apps, No-AI search engines.

A Chromium patch-series fork of Bare is **not** buildable in this environment
(sandbox has no 32 GB RAM/100 GB disk/Android SDK farm; GitHub-hosted runners
have ~14 GB disks). That path requires the user's own Docker build machine
following `docs/build-from-source.md` — at which point RAGO's Kotlin codebase
would be replaced, not ported.
