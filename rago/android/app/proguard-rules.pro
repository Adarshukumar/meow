# RAGO: keep the JS bridge entry points (called from injected scripts).
-keepclassmembers class app.rago.browser.RagoBridge {
    @android.webkit.JavascriptInterface <methods>;
}
