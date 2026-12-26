package com.swiftweb.browser

import com.swiftweb.browser.util.SearchEngine
import com.swiftweb.browser.util.UrlUtils
import org.junit.Assert.assertEquals
import org.junit.Test

class UrlUtilsTest {

    @Test
    fun bareHostBecomesHttps() {
        assertEquals("https://example.com", UrlUtils.toUrl("example.com", SearchEngine.GOOGLE))
    }

    @Test
    fun fullUrlIsKept() {
        assertEquals("https://a.b/c?d=1", UrlUtils.toUrl("https://a.b/c?d=1", SearchEngine.DDG))
        assertEquals("about:blank", UrlUtils.toUrl("about:blank", SearchEngine.DDG))
    }

    @Test
    fun plainTextUsesSearchEngineWithEncoding() {
        assertEquals(
            "https://www.google.com/search?q=hello%20world",
            UrlUtils.toUrl("hello world", SearchEngine.GOOGLE)
        )
        assertEquals("https://duckduckgo.com/?q=cats", UrlUtils.toUrl("cats", SearchEngine.DDG))
        assertEquals("https://www.bing.com/search?q=a%26b", UrlUtils.toUrl("a&b", SearchEngine.BING))
    }

    @Test
    fun emptyInputIsBlankPage() {
        assertEquals("about:blank", UrlUtils.toUrl("   ", SearchEngine.GOOGLE))
    }

    @Test
    fun localhostWithPortIsTreatedAsAddress() {
        assertEquals("https://localhost:8080", UrlUtils.toUrl("localhost:8080", SearchEngine.GOOGLE))
    }

    @Test
    fun unknownEngineKeyFallsBackToGoogle() {
        assertEquals(SearchEngine.GOOGLE, SearchEngine.byKey("nope"))
        assertEquals(SearchEngine.BING, SearchEngine.byKey("bing"))
    }
}
