package com.swiftweb.browser

import com.swiftweb.browser.data.Bookmark
import com.swiftweb.browser.util.BookmarkIO
import org.junit.Assert.assertEquals
import org.junit.Test

class BookmarkIOTest {

    @Test
    fun roundTripKeepsUrlAndTitleWithSpecialCharacters() {
        val html = BookmarkIO.toNetscapeHtml(
            listOf(Bookmark(id = 1, title = "A & B <tag>", url = "https://x.com/?a=1&b=2", createdAt = 1000))
        )
        assertEquals(
            listOf("https://x.com/?a=1&b=2" to "A & B <tag>"),
            BookmarkIO.parse(html)
        )
    }

    @Test
    fun parsesNetscapeFileFromOtherBrowsers() {
        val html = """
            <DT><H3>Folder</H3>
            <DL><p>
              <DT><A HREF="https://one.example" ADD_DATE="12">One</A>
              <DT><A HREF="http://two.example/">Two <b>bold</b></A>
              <DT><A HREF="place:sort=8">Skipped internal link</A>
              <DT><A HREF="javascript:alert(1)">Skipped script</A>
            </DL>
        """.trimIndent()
        assertEquals(
            listOf("https://one.example" to "One", "http://two.example/" to "Two bold"),
            BookmarkIO.parse(html)
        )
    }

    @Test
    fun emptyInputGivesNoBookmarks() {
        assertEquals(emptyList<Pair<String, String>>(), BookmarkIO.parse(""))
    }
}
