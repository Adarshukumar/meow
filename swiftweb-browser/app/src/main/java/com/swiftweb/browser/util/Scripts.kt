package com.swiftweb.browser.util

import org.json.JSONObject

/** Small JavaScript snippets injected into pages. All are original code. */
object Scripts {

    /**
     * Runs before any page script. When WebRTC is disabled it removes the
     * peer-connection constructors so sites cannot open peer connections.
     */
    fun documentStart(webrtcBlocked: Boolean): String? {
        if (!webrtcBlocked) return null
        return """
            (function () {
              try {
                Object.defineProperty(window, 'RTCPeerConnection', { value: undefined, configurable: true });
                Object.defineProperty(window, 'webkitRTCPeerConnection', { value: undefined, configurable: true });
              } catch (e) {}
            })();
        """.trimIndent()
    }

    /** Injects or replaces a <style> element with [css]. */
    fun injectCss(css: String, id: String = "swiftweb-style"): String =
        "(function(){var s=document.getElementById('$id');" +
            "if(!s){s=document.createElement('style');s.id='$id';" +
            "(document.head||document.documentElement).appendChild(s);}" +
            "s.textContent=${JSONObject.quote(css)};})();"

    /** Night-mode fallback for WebViews without algorithmic force-dark. */
    fun nightFallback(): String = injectCss(
        "html{filter:invert(1) hue-rotate(180deg)!important;background:#fff!important}" +
            "img,video,picture,iframe,canvas{filter:invert(1) hue-rotate(180deg)!important}",
        id = "swiftweb-night"
    )

    /**
     * One-shot element picker. The next click is swallowed, a CSS selector for the
     * clicked element is built and sent to the native bridge SwiftWebBridge.
     */
    const val PICK_ELEMENT = """
(function () {
  if (window.__swPickActive) { return; }
  window.__swPickActive = true;
  function selectorFor(el) {
    if (el.id) { return '#' + CSS.escape(el.id); }
    var parts = [];
    while (el && el.nodeType === 1 && el !== document.body && parts.length < 4) {
      var p = el.tagName.toLowerCase();
      if (el.classList.length) {
        p += '.' + Array.prototype.slice.call(el.classList, 0, 2).map(function (c) { return CSS.escape(c); }).join('.');
      }
      parts.unshift(p);
      el = el.parentElement;
    }
    return parts.join(' > ');
  }
  function onPick(e) {
    e.preventDefault();
    e.stopPropagation();
    document.removeEventListener('click', onPick, true);
    window.__swPickActive = false;
    SwiftWebBridge.onPicked(location.hostname, selectorFor(e.target));
  }
  document.addEventListener('click', onPick, true);
})();
"""
}
