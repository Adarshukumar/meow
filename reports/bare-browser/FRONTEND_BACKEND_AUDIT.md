# Bare Browser — front-end / back-end audit (from the copied codebase)

Codebase copied into this repo at `bare-browser/` (upstream
https://github.com/BareBrowser/bare-browser, commit
`4cf0cd34d67f4e7b4a75a612439c6f3454526015`, "2.3.0", 2026-12-24; cloned
2026-12-27, `.git` stripped, see `bare-browser/UPSTREAM.md`). Companion:
`BARE_DEEP_ANALYSIS.md` (creation pipeline + feature deep-dive). This audit
reads the **patches themselves** — front-end (Java UI/res) and back-end
(C++/GN/build/network) — and lists issues found in the code as shipped.

Method: touched-file census over all 524 patches (1,756 distinct Chromium
files / 3,943 touches), creation-patch sampling per subsystem
(`0000007`, `0000041`, `0000056`, `0000196`, `0000500`, `0000567`…), docs
(`network-behaviour.md`, `build-constraints.md`, `reproducibility.md`,
`build-from-source.md`), i18n string-add census per locale, TODO census.

## How the front-end works (UI layer inside the patches)

- **Entry & shell**: `ChromeTabbedActivity` (25 patch touches) / `ChromeActivity`
  (19) host everything; `ToolbarManager.java` is the single most-patched file
  (40) — toolbar state, menu, and Bare's adaptive bar all funnel through it.
- **Bare's own UI package** `org.chromium.chrome.browser.bare.*` (~120 touches):
  `BareWelcomeOverlay` (26 — first-run gate), `adaptive/` (bar controller 404-line
  new file in `0000567`, gesture machine, rail/stage views), `settings/`
  (toolbar settings fragment + **live preview preference**, settings layout),
  `BareVerticalTabsDrawer` (left slide-in tabs, from `0000196`), `translate/`
  (`BarePageTranslator`, from `0000174`), `BareUboPanel` (from `0000604`),
  `BareToolbarActionCatalogue` (the assignable-action registry for bottom bar).
- **Settings IA**: `main_preferences.xml` (18 touches) restructured into
  *Your Browser / Preferences & tools / Bare*; every new pref registers centrally
  in `ChromePreferenceKeys.java` (52 touches) under a `bare.*` namespace
  (e.g. `bare.background_media_playback`, patch `0000041`) and surfaces to Java
  via Chromium's generated Pref class.
- **Tabs UI** lives partly in Chromium's `features/tab_ui` module
  (row binders, view-mode, incognito pane — all with junit tests in-patch).
- **Extensions UI**: toolbar coordinators (`ExtensionsToolbarCoordinatorImpl`,
  `ExtensionActionPopup`, menus/sheets) + phone-sized management page;
  uBO gets a native panel (`BareUboPanel` + injected `bare_ubo_panel_js.js`)
  instead of only the extension popup.
- **i18n**: `bare_translations.xml` in **20 locales**, ~980–985 strings each
  (census below); default strings in `android_chrome_strings.grd` (71 touches).
- **Tests ship in the patches**: 32 junit files touched — e.g.
  `BareIncognitoLockPolicyUnitTest`, `BareTabRowViewBinderUnitTest`,
  `BareCrxDownloadWatcherUnitTest`, `BareMediaMenuGuardUnitTest`,
  `BarePageTranslationUnitTest`, `BareAppMenuCustomizationUnitTest`.

## How the back-end works (engine, native, build, network)

- **Native side**: new C++ under `chrome/browser/bare/` (~103 touches) +
  `chrome/browser/extensions/bare_bundled_extensions_loader.cc` (122 lines,
  `0000056`) which installs the bundled uBO `.crx` (copied pre-build to
  `chrome/browser/resources/bare/ublock_origin.crx`); `bare_filter_subscriber.cc`
  keeps BareFilter subscribed (daily fetch). JNI bridges per subsystem:
  `BarePasswordsBridge`, `BareBackupBridge`, `BarePlayerBridge`,
  `BareCanvasBlockBridge` (registered in `0000500`-era patches, with native
  `bare_passwords_*` / `bare_backup_*` unittest targets).
- **Blink/renderer**: 52 touches (hardened-JS behaviors, media handling).
- **De-Googling is done at the manifest level, properly**: patch `0000007`
  removes GCM permission/services *and* strips Firebase's merged-in receiver
  with `tools:node="remove"`, with comments explaining why omission alone
  fails (library manifest merger re-adds). This is the correct technique.
- **Component updater**: deliberately kept (CRLSet, PKI Metadata, Cert Error
  Assistant, File Type Policies, Origin Trials, Safety Tips, Crowd Deny) —
  12 components dropped in `0000082`, Actor Safety Lists in `0000149`,
  prediction-model in `0000388`, Captcha Providers kept ("purpose not clear
  enough to remove confidently").
- **Build pipeline**: Docker (ubuntu:22.04) volume holds the Chromium checkout
  (never committed); `git apply --index patches/*.patch` on pinned
  `320e043c…` → copy uBO crx → `tools/version.py gn <abi>` args →
  `gn gen` → `autoninja chrome_public_apk` → `tools/sign-release.sh`
  (key outside repo) → `tools/apk-content-hash.py` reproducibility check.
  GN load-bearers: `is_desktop_android=true`, official build, proprietary
  codecs, Google services off, **`disable_fieldtrial_testing_config=true`**.
- **Measured network behavior** (their doc, Pixel 3 capture): besides the
  updater (incl. plain-HTTP component fetches from `edgedl.me.gvt1.com`) and
  Widevine preprovisioning to `googleapis.com` at startup, first-run traffic is
  mostly uBO fetching its default lists; update check ≤1/day to GitHub with
  `User-Agent: Bare/<version>` only; choosing Google search re-enables
  suggestions-on-focus/preconnect/prewarm/Touch-to-Search (documented).
- **Bare Passwords crypto**: random 32-byte key wrapped by an Android Keystore
  key; only passwords + 2FA secrets encrypted (hosts/users/account names
  plaintext in 2.1); lock-before-reveal with 60 s grace; key **not** bound to
  screen lock; vault deletion destroys key then overwrites files at restart;
  clipboard auto-clear 60 s. Patch `0000501` cuts Chromium password-manager
  phone-home (leaked-password check, gstatic rules, reputation checks).

## Front-end issues found

| # | Issue | Evidence |
|---|---|---|
| F1 | **Consent ordering**: uBO is installed and fetches its filter lists *before* the welcome screen asks whether the user wants an ad blocker (declining removes it after the fact). Network activity precedes consent. | `network-behaviour.md` (first-run capture) |
| F2 | **Web Store layout overflow**: store served desktop UA at phone width → front/category pages still desktop-layout, "some rows run off the side" (their words). | `network-behaviour.md` |
| F3 | **Churn hotspots**: `android_chrome_strings.grd` patched 71×, `channel_constants.xml` 43×, `main_preferences.xml` 18×, `BareWelcomeOverlay` 26× — every Chromium rebase conflicts exactly here. | Patch census |
| F4 | **i18n drift**: locale string-add census — es/ar/de/fr/hi/in/pt-BR/ru/tr = 985; ja 984, vi 983, tl 982, bn/es-rUS/ms/pl/zh-*/it = 980. Up to 5 strings missing in several locales. | Census script over patches |
| F5 | **Gesture-only affordances**: swipe-on-bar tab switching + tap-hold secondaries are implemented in a bespoke `AdaptiveGestureMachine` (touch-slop/animation by hand, `0000567`); no visible hint system found in sampled patches → discoverability and TalkBack/switch-access risk (needs on-device verification). | `0000567` |
| F6 | **Icon asset sprawl**: new adaptive icons registered by hand per density (patch `0000196` enumerates hdpi→xxxhdpi + anydpi-v26 + round/mono variants) — easy to miss a density/variant; asset weight grows per variant (Light/Dark/Retro picker). | `0000196` |
| F7 | **Quick-start defaults tension**: Quick start sets Google search + translate-on, whose measured network effects (suggestions on focus, preconnect, prewarm) enlarge the footprint of a privacy-positioned browser until the user dives into setup. | `network-behaviour.md` |
| F8 | **No x86 build** → no emulator testing; all frontend QA needs a physical ARM device. | README ("no x86 build") |
| F9 | **Undocumented patches**: 524 patches "carry no descriptions" (their doc) — frontend changes are only discoverable by diff archaeology; newcomer onboarding cost is high. | `docs/patches.md` |

## Back-end issues found

| # | Issue | Evidence |
|---|---|---|
| B1 | **Fieldtrial trap**: without `disable_fieldtrial_testing_config=true`, upstream's `fieldtrial_testing_config.json` overrides code defaults and *several patches become inert* — a silent-wrong-build failure mode. | `build-from-source.md`, `build-constraints.md` |
| B2 | **GN coupling asserts**: XR flags can't all go off (`enable_vr` must stay for omnibox icons — patch `0000008` guards call sites); three more flags blocked by single asserts. Upstream-coupled build fragility. | `build-constraints.md` |
| B3 | **No CI compilation**: the only workflow is the BareFilter waiting-period gate; a broken patch is discovered after a local hours-long build. Reproducibility proven same-container only ("not yet proven: different hardware"). | `.github/workflows/`, `reproducibility.md` |
| B4 | **Deliberate Google contact remains**: component updater registers the install (id, version, install date, cohort) and fetches signed components over **plain HTTP** from `edgedl.me.gvt1.com`; Widevine preprovisioning hits `googleapis.com` ~1 min after startup even if no protected video is ever played; Captcha Providers kept because its purpose "is not clear enough to remove confidently". | `network-behaviour.md` |
| B5 | **Safe Browsing absence is a real protection gap**: correctly removed as fake UI (`0000077`), but uBO's three lists are smaller than Google's — documented residual risk that malicious sites get through. | `network-behaviour.md` |
| B6 | **Bare Passwords 2.1 metadata exposure**: hosts, usernames, 2FA account names stored **unencrypted**; Keystore key not tied to screen lock, so app-context code/root reads the vault without the lock the UI asks for; CSV export deliberately leaves spreadsheet formulas unescaped (re-import integrity over spreadsheet safety). | `network-behaviour.md` |
| B7 | **Split behavior by build flavor**: Play build compiles the update check out (patch `0000210` gap) — two behavioral variants to maintain; GitHub check sends a versioned UA ≤1/day (fingerprintable, minimal). | `patches.md`, `network-behaviour.md` |
| B8 | **Bundled-binary trust**: uBO arrives as a 4 MB signed `.crx` copied in pre-build (outside the reviewable patch series by design); its self-update checks jsDelivr ~5-hourly carrying extension id/version/OS/arch/UA. | `BUILDING.md`, `network-behaviour.md` |
| B9 | **Push silently dead via Google route**: FCM receiver removed (`0000007`) so Google-routed web-push subscriptions deliver *nothing* — a site can appear subscribed while messages never arrive, unless the user picks a distributor app (`0000176`, intent-tested only with a stand-in). | `network-behaviour.md` |
| B10 | **Resource floor / bus factor**: ≥32 GB RAM VM, ~100 GB disk, hours per build (worse under Rosetta); the Chromium checkout lives in a Docker volume and "is never pushed anywhere" — reproducible only via patches+docs on one machine. | `BUILDING.md`, `build-from-source.md` |
| B11 | **Rebase debt**: numbering gaps (`0000114/117` killed by upstream 157/158, `0000298–323` reserved, Passwords merged into 6 patches) show series-wide churn per Chromium milestone; `tools/version.py` single-digit BUILD refuses a 10th rebuild of one version. | `patches.md`, `VERSION` |
| B12 | **Permission-list noise**: `ACCESS_LOCAL_NETWORK` declared (Chromium 159) though Bare itself makes no local-network request — store-form/review friction, documented. | `network-behaviour.md` |

## Strengths worth copying (audit fairness)

- **Code cleanliness**: only **7** TODO/FIXME/XXX/HACK markers across ~160k added lines.
- **Tests in the patches**: junit + native unittest targets registered alongside features (lock policy, tab binders, CRX watcher, media probe/guard, translation, backup/passwords).
- **Manifest surgery done right** (`0000007`): `tools:node="remove"` with explanatory comments instead of naive element deletion.
- **Honesty as documentation**: measured network behavior (sockets + network log, not intentions), build-constraints ledger, reproducibility limits stated plainly ("not yet proven…different hardware"), CrashLab logs truncate URLs to scheme+host.
- **Signing/versioning discipline**: own key, published cert fingerprint, per-ABI versionCode scheme preventing 32-bit-over-64-bit updates, content-hash reproducibility check.

## The copied base in this repo

`bare-browser/` is a verbatim copy of upstream (only `.git` removed; upstream
commit recorded in `bare-browser/UPSTREAM.md`). To build it you need Docker +
32 GB RAM + ~100 GB disk and follow `bare-browser/docs/build-from-source.md`
exactly — that environment does not exist in this sandbox or GitHub-hosted CI
(14 GB disks), so the copied base is **study/adoption-ready, not buildable here**.
Rebranding to RAGO would touch: `chrome_public_manifest_package` GN arg
(single point for the application id), `VERSION` + `tools/version.py`, app-name
strings in `android_chrome_strings.grd`, launcher icons (`bare_icon_v5*`),
welcome-overlay copy, and a fresh signing key. The BSD-3 license (theirs +
Chromium's) permits this with attribution (see `bare-browser/NOTICE`/`LICENSE`).
