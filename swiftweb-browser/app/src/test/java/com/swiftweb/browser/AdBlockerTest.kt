package com.swiftweb.browser

import com.swiftweb.browser.data.AdBlocker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class AdBlockerTest {

    @Before
    fun resetFilters() {
        AdBlocker.load("")
    }

    @Test
    fun builtInAdHostsMatchSubdomains() {
        assertTrue(AdBlocker.isAdHost("doubleclick.net"))
        assertTrue(AdBlocker.isAdHost("ad.doubleclick.net"))
        assertFalse(AdBlocker.isAdHost("example.com"))
        assertFalse(AdBlocker.isAdHost("notdoubleclick.net"))
    }

    @Test
    fun trackerHostsAreSeparateFromAds() {
        assertTrue(AdBlocker.isTrackerHost("www.google-analytics.com"))
        assertFalse(AdBlocker.isAdHost("www.google-analytics.com"))
    }

    @Test
    fun networkRulesFromFilterListAreApplied() {
        AdBlocker.load("! comment\n[Adblock Plus 2.0]\n||ads.example.org^\n")
        assertTrue(AdBlocker.isAdHost("cdn.ads.example.org"))
        assertFalse(AdBlocker.isAdHost("example.org"))
    }

    @Test
    fun cosmeticDomainRuleAppliesToSubdomain() {
        AdBlocker.load("site.com##.banner")
        val css = AdBlocker.cosmeticCss("news.site.com", emptySet(), includeLists = true)
        assertTrue(css.contains(".banner{display:none!important}"))
        assertEquals("", AdBlocker.cosmeticCss("other.org", emptySet(), includeLists = true))
    }

    @Test
    fun genericCosmeticRuleAppliesEverywhere() {
        AdBlocker.load("##.ad-slot")
        assertTrue(AdBlocker.cosmeticCss("any.page", emptySet(), true).contains(".ad-slot{"))
    }

    @Test
    fun listsCanBeSwitchedOffForCosmeticRules() {
        AdBlocker.load("##.ad-slot")
        assertEquals("", AdBlocker.cosmeticCss("any.page", emptySet(), includeLists = false))
    }

    @Test
    fun manualHideRulesAreScopedToTheirHost() {
        val rules = setOf("example.com##div#promo")
        assertTrue(AdBlocker.cosmeticCss("www.example.com", rules, false).contains("div#promo{display:none!important}"))
        assertEquals("", AdBlocker.cosmeticCss("evil.com", rules, false))
    }

    @Test
    fun exceptionDomainsAreIgnored() {
        AdBlocker.load("~site.com,other.com##.x")
        assertEquals("", AdBlocker.cosmeticCss("site.com", emptySet(), true))
        assertTrue(AdBlocker.cosmeticCss("other.com", emptySet(), true).contains(".x{"))
    }
}
