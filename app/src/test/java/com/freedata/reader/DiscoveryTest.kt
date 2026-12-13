package com.freedata.reader
import org.junit.Assert.*
import org.junit.Test
class DiscoveryTest {
    @Test fun extractsOnlyCanonicalFacebookPostLinks() {
        val html = """<a href="/reader/posts/123/?tracking=1">a</a>
          <a href="https://www.facebook.com/reader/posts/123/">duplicate</a>
          <a href="/groups/g/posts/99">group</a><a href="https://evil.test/a/posts/55">bad</a>
          <a href="/reader/photos/1">photo</a>"""
        assertEquals(listOf("https://www.facebook.com/reader/posts/123", "https://www.facebook.com/groups/g/posts/99"),
            PostInspector.postLinks(html, "https://www.facebook.com/reader"))
    }
    @Test fun extractsPublicPostLinksFromStructuredData() {
        val html = """<script type="application/json">{"payload":{"stories":[{"url":"https://www.facebook.com/good/posts/pfbidABC123?tracking=1"},{"permalink":"https://www.facebook.com/groups/g/posts/77"},{"url":"https://evil.example/good/posts/99"}]}}</script>"""
        assertEquals(listOf("https://www.facebook.com/good/posts/pfbidABC123", "https://www.facebook.com/groups/g/posts/77"), PostInspector.postLinks(html, "https://www.facebook.com/good"))
    }
    @Test fun rejectsOtherBaseDomains() { assertTrue(PostInspector.postLinks("<a href='/a/posts/1'>", "https://evil.test").isEmpty()) }
    @Test fun acceptsPublicGroupPermalinks() {
        assertEquals(
            listOf("https://www.facebook.com/groups/g/permalink/99"),
            PostInspector.postLinks("<a href='/groups/g/permalink/99'>chapter</a>", "https://www.facebook.com/groups/g"))
    }
    @Test fun acceptsPublicSharePostLinksUsedByChapterLists() {
        assertEquals(
            listOf(
                "https://www.facebook.com/share/p/15nUZtCMnK",
                "https://www.facebook.com/share/p/1FkFPzU3Tr"),
            PostInspector.postLinks(
                "<a href='/share/p/15nUZtCMnK/'>الفصل 1</a><a href='/share/p/1FkFPzU3Tr/'>الفصل 2</a>",
                "https://www.facebook.com/share/1E8ALYVDMH/"))
    }
}
