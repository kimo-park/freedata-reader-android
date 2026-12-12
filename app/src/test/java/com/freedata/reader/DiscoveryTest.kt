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
    @Test fun rejectsOtherBaseDomains() { assertTrue(PostInspector.postLinks("<a href='/a/posts/1'>", "https://evil.test").isEmpty()) }
}
