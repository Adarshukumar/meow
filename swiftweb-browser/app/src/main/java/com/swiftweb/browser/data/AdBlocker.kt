package com.swiftweb.browser.data

import java.util.Locale

/**
 * Original, minimal content blocker.
 *
 * - Network blocking by host (ads and trackers), including subdomains.
 * - Cosmetic blocking: parses Adblock-Plus style "##selector" rules from user
 *   filter subscriptions and injects them as display:none CSS.
 * - Manual element hiding rules are passed in by the caller.
 */
object AdBlocker {

    private val DEFAULT_AD_HOSTS = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google.com", "taboola.com", "outbrain.com", "criteo.com",
        "adnxs.com", "moatads.com", "amazon-adsystem.com", "rubiconproject.com",
        "pubmatic.com", "openx.net", "smartadserver.com", "advertising.com",
        "adform.net", "popads.net", "propellerads.com"
    )

    private val TRACKER_HOSTS = setOf(
        "google-analytics.com", "googletagmanager.com", "scorecardresearch.com",
        "hotjar.com", "mixpanel.com", "segment.io", "segment.com", "newrelic.com",
        "nr-data.net", "quantserve.com", "chartbeat.com", "crazyegg.com",
        "fullstory.com", "bugsnag.com"
    )

    @Volatile private var customAdHosts: Set<String> = emptySet()
    @Volatile private var genericHide: Set<String> = emptySet()
    @Volatile private var siteHide: Map<String, Set<String>> = emptyMap()

    fun isAdHost(host: String?): Boolean =
        matches(host, DEFAULT_AD_HOSTS) || matches(host, customAdHosts)

    fun isTrackerHost(host: String?): Boolean = matches(host, TRACKER_HOSTS)

    /** Replaces the custom filter data with the parsed contents of [text]. */
    fun load(text: String) {
        val hosts = HashSet<String>()
        val generic = HashSet<String>()
        val site = HashMap<String, MutableSet<String>>()

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) continue

            val hideAt = line.indexOf("##")
            if (hideAt >= 0) {
                val domains = line.substring(0, hideAt)
                val selector = line.substring(hideAt + 2).trim()
                if (selector.isEmpty() || selector.length > 200) continue
                if (domains.isEmpty()) {
                    generic += selector
                } else {
                    domains.split(',')
                        .map { it.trim().lowercase(Locale.ROOT) }
                        .filter { it.isNotEmpty() && !it.startsWith("~") }
                        .forEach { site.getOrPut(it) { HashSet() } += selector }
                }
            } else if (line.startsWith("||")) {
                val body = line.substring(2)
                val domain = body.takeWhile { it.isLetterOrDigit() || it == '.' || it == '-' }
                    .lowercase(Locale.ROOT)
                val rest = body.substring(domain.length)
                if (domain.isNotEmpty() && (rest.isEmpty() || rest.startsWith("^"))) {
                    hosts += domain
                }
            }
        }

        customAdHosts = hosts
        genericHide = generic
        siteHide = site
    }

    /**
     * Builds the CSS to hide elements on [host]. Each selector gets its own rule
     * so one invalid selector cannot disable the others.
     */
    fun cosmeticCss(host: String?, userRules: Set<String>, includeLists: Boolean): String {
        val selectors = LinkedHashSet<String>()
        val h = host?.lowercase(Locale.ROOT).orEmpty()

        if (includeLists) {
            selectors += genericHide
            if (h.isNotEmpty()) {
                forEachDomainSuffix(h) { d -> siteHide[d]?.let { selectors += it } }
            }
        }
        if (h.isNotEmpty()) {
            for (rule in userRules) {
                val at = rule.indexOf("##")
                if (at <= 0) continue
                val domain = rule.substring(0, at)
                if (h == domain || h.endsWith(".$domain")) {
                    selectors += rule.substring(at + 2)
                }
            }
        }
        return selectors.take(500).joinToString("") { "$it{display:none!important}" }
    }

    private fun matches(host: String?, set: Set<String>): Boolean {
        if (host.isNullOrEmpty() || set.isEmpty()) return false
        var found = false
        forEachDomainSuffix(host.lowercase(Locale.ROOT)) { d -> if (d in set) found = true }
        return found
    }

    /** Calls [action] with "a.b.com", "b.com", "com" for input "a.b.com". */
    private inline fun forEachDomainSuffix(host: String, action: (String) -> Unit) {
        var h = host
        while (true) {
            action(h)
            val dot = h.indexOf('.')
            if (dot < 0) return
            h = h.substring(dot + 1)
        }
    }
}
