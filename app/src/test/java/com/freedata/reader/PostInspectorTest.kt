package com.freedata.reader

import org.junit.Assert.*
import org.junit.Test

class PostInspectorTest {
    @Test fun acceptsOnlyHttpsSocialPostDomains() {
        assertTrue(PostInspector.allowedUrl("https://www.facebook.com/share/example/"))
        assertTrue(PostInspector.allowedUrl("https://fb.watch/example"))
        listOf("http://facebook.com/post", "https://facebook.com.evil.example/post",
            "https://evilfacebook.com/", "https://facebook.com@evil.example/",
            "https://user@facebook.com/", "https://facebook.com:444/", "https://127.0.0.1/",
            "https://facebook.com/#frag", "file:///etc/passwd", "https://instagram.com/")
            .forEach { assertFalse(it, PostInspector.allowedUrl(it)) }
    }
    @Test fun cdnHostBoundaryIsStrict() {
        assertTrue(PostInspector.allowedUrl("https://scontent.xx.fbcdn.net/image?oh=123", image = true))
        assertTrue(PostInspector.allowedUrl("https://cdninstagram.com/a.jpg", image = true))
        assertFalse(PostInspector.allowedUrl("https://fbcdn.net.evil.example/a.jpg", image = true))
        assertFalse(PostInspector.allowedUrl("https://facebook.com/a.jpg", image = true))
    }
    @Test fun parsesPublicOpenGraphWithoutAssumingAChapter() {
        val result = PostInspector.parse("""<html><head>
            <meta property="og:title" content="Demo Publisher">
            <meta property="og:description" content="Chapter 2 &amp; story">
            <meta property="og:image" content="https://scontent.xx.fbcdn.net/example.jpg?x=1&amp;y=2">
            </head></html>""")
        assertEquals("Demo Publisher", result.title)
        assertEquals("Chapter 2 & story", result.description)
        assertTrue(result.hasFacebookImage)
    }
    @Test fun neverAcceptsForeignOrMissingImage() {
        assertFalse(PostInspector.parse("<meta property='og:image' content='https://evil.example/p.jpg'>").hasFacebookImage)
        assertFalse(PostInspector.parse("<html>Login required</html>").hasFacebookImage)
    }
    @Test fun acceptsLongSignedImageUrl() {
        val image = "https://scontent.fbcdn.net/image?signature=" + "a".repeat(800)
        assertTrue(PostInspector.parse("<meta property='og:image' content='$image'>").hasFacebookImage)
    }
}
