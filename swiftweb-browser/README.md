# SwiftWeb Browser

An original, lightweight Android browser built on the system WebView (API 21+).
It is written from scratch with its own name, package, icon and UI. It is inspired
only by the general idea of a small, fast, privacy-minded browser. No code, assets,
icons or layouts were copied from any other browser.

- Package: `com.swiftweb.browser`
- minSdk 21 (Android 5.0) · targetSdk 34 · Kotlin · Room · androidx.webkit

## Features

| Area | What it does |
|---|---|
| Rendering | System WebView with JavaScript, DOM storage, wide viewport, zoom controls |
| Tabs | Text-only tab list (title or URL), new tab, new incognito tab, close current tab, swipe the toolbar or bottom bar to switch tabs |
| Bookmarks | Add, edit (long-press), delete, import and export in Netscape bookmark HTML |
| History | Recorded for normal tabs, list view, copy link (long-press), clear |
| Incognito | Tab does not write history or bookmarks, and does not use the HTTP cache (see limits) |
| Ad blocker | Built-in ad and tracker host list, plus your own filter lists (`||domain^` network rules and `##selector` cosmetic rules) |
| Manual hide | Menu > Hide element, then tap an element on the page; the selector is saved per site |
| Tracker blocking | Separate toggle with its own host list |
| Popup blocker | Blocks `window.open` that is not triggered by a user tap |
| WebRTC toggle | When off, `RTCPeerConnection` is removed before page scripts run |
| Night mode | WebView force-dark where supported, CSS invert fallback otherwise |
| Desktop mode | Desktop user agent derived from the WebView default |
| Translate | Opens the page through the Google Translate web page |
| Find in page | Search with match highlighting, next and previous |
| Search engine | Cycle from the toolbar icon, or pick in Settings: Google, DuckDuckGo, Bing |
| Save page | Saves the page as a `.mht` web archive in app storage |
| Data saver | Option to block images |
| Homepage | Configurable in Settings |
| Font size | Text zoom from 50% to 200% |
| QR scan | Scans a code and opens it as a link or search |
| Downloads | Android `DownloadManager`, file name from the server headers |
| Clear data | Cache, cookies, WebStorage, form data, WebView history and browser history |
| External links | `mailto:`, `tel:`, `intent://` and other app links open in the matching app |

## Project layout

```
swiftweb-browser/
  app/src/main/java/com/swiftweb/browser/
    MainActivity.kt            tabs, WebView setup, toolbar, menus, downloads, hide-element picker
    data/AppDatabase.kt        Room entities and DAOs (bookmarks, history)
    data/Prefs.kt              settings in SharedPreferences
    data/AdBlocker.kt          host blocking and cosmetic CSS generation
    ui/BookmarksActivity.kt    bookmark list, import and export
    ui/HistoryActivity.kt      history list
    ui/SettingsActivity.kt     settings screen
    ui/RowAdapter.kt           shared text-row adapter
    util/Scripts.kt            injected JavaScript (WebRTC off, element picker, CSS)
    util/FilterSync.kt         background download of filter lists
    util/BookmarkIO.kt         Netscape bookmark HTML read and write
    util/UrlUtils.kt           address-bar input to URL or search
  app/src/test/              JVM unit tests (URL, ad block, bookmark HTML)
  app/src/main/res/            layouts, menus, strings, theme, adaptive icon
```

## Build

Requirements: JDK 17, Android SDK Platform 34 and Build-Tools 34, Gradle 8.2.

**Automatic (GitHub Actions):** every push to `arena/cc45375f-meow` that touches this
folder runs `.github/workflows/build-apk.yml`. It runs the unit tests, builds the debug
APK, and publishes it on the repository's Releases page as `SwiftWeb-Browser.apk`.

**Locally:**

```bash
cd swiftweb-browser
gradle --no-daemon testDebugUnitTest   # unit tests
gradle --no-daemon assembleDebug       # APK: app/build/outputs/apk/debug/app-debug.apk
```

Or open the `swiftweb-browser` folder in Android Studio and run it from there.

**Install on a phone:** copy `SwiftWeb-Browser.apk` to the phone, open it, and allow
installs from that source when Android asks. The debug build is signed with Android's
debug key, so it installs directly but is not suitable for Play Store distribution.

## Known limits

- **Incognito is partial.** Android WebView keeps one cookie store for the whole app,
  so incognito tabs share cookies with normal tabs. Incognito stops history and
  bookmark writes and skips the HTTP cache, but it is not a full isolated session.
  Use "Clear browsing data" to remove cookies.
- **Page permission requests are declined.** Camera, microphone and location prompts
  from pages are denied. The WebRTC toggle controls peer connections only.
- **Ad blocking is basic.** It blocks by host and applies CSS hiding. It does not
  support scriptlet or extended ABP syntax, and the built-in lists are a small starter set.
- **Chrome stays in the system theme.** Night mode darkens web pages only.
- **Save page** writes a `.mht` archive, which some viewers cannot open.
- **Testing.** Unit tests cover URL handling, ad-block rules and bookmark HTML.
  Browser behaviour (rendering, downloads, the element picker) is not covered by
  automated tests and should be checked by hand on a device.

## Disclaimer

This is an original implementation for the SwiftWeb Browser project. It is not affiliated
with, and does not reuse code, assets or UI from, any other browser application.
