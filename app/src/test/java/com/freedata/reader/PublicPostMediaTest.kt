package com.freedata.reader
import org.junit.Assert.*
import org.junit.Test
class PublicPostMediaTest {
    @Test fun extractOnlyValidPublicImageRecordsInDocumentOrder() {
        val html = """<script type="application/ld+json">{"@type":"SocialMediaPosting","image":[{"contentUrl":"https://scontent.fbcdn.net/a.jpg?sig=1","width":300,"height":3500},{"contentUrl":"https://bad.example/b.jpg","width":300,"height":100},{"contentUrl":"https://scontent.fbcdn.net/b.jpg?sig=1","width":400,"height":1000}]}</script>
          <script type="application/ld+json">{"@type":"SocialMediaPosting","image":[{"contentUrl":"https://scontent.fbcdn.net/a.jpg?sig=2","width":300,"height":3500}]}</script><div>+7</div>"""
        val r = PublicPostMedia.parseEmbed(html)
        assertEquals(2, r.images.size); assertEquals(300, r.images[0].width); assertTrue(r.hasMore)
    }
    @Test fun ignoresMalformedOrUnrelatedDataAndOversizedImages() {
        val html = """<script type="application/ld+json">not json</script><script type="application/ld+json">{"@type":"Person","image":[{"contentUrl":"https://x.fbcdn.net/a","width":3,"height":3}]}</script><script type="application/ld+json">{"@type":"SocialMediaPosting","image":[{"contentUrl":"https://x.fbcdn.net/a","width":20000,"height":50000}]}</script>"""
        assertTrue(PublicPostMedia.parseEmbed(html).images.isEmpty())
        assertFalse(PublicPostMedia.parseEmbed(html).hasMore)
    }
    @Test fun embedUrlEncodesAndRequiresFacebook() {
        val url = PublicPostMedia.embedUrl("https://www.facebook.com/name/posts/123")
        assertTrue(url.startsWith("https://www.facebook.com/plugins/post.php?href=https%3A%2F%2F"))
        assertThrows(IllegalArgumentException::class.java) { PublicPostMedia.embedUrl("https://bad.example/") }
    }
}
