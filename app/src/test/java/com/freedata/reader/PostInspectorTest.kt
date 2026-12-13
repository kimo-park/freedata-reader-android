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

    @Test fun shareLinksAreOpaqueSourcesNotPagesNamedShare() {
        val source = "https://www.facebook.com/share/1DL8TpGPcb/"
        assertEquals(listOf(source), PostInspector.timelineCandidates(source))
    }

    @Test fun discoveryParsesRelativeLinksAgainstTheFinalRedirectUrl() {
        val source = "https://www.facebook.com/share/1DL8TpGPcb/"
        val finalUrl = "https://www.facebook.com/publisher"
        val links = PostInspector.discover(source) { requested ->
            assertEquals(source, requested)
            HtmlPage("<a href='/publisher/posts/123'>Chapter</a>", finalUrl)
        }
        assertEquals(listOf("https://www.facebook.com/publisher/posts/123"), links)
    }

    @Test fun discoveryDoesNotHideLoginFailureAsAnEmptyPage() {
        val source = "https://www.facebook.com/share/1DL8TpGPcb/"
        try {
            PostInspector.discover(source) {
                throw FetchFailure(Failure.LOGIN_WALL, "login required")
            }
            fail("the login failure must reach the scanner")
        } catch (e: FetchFailure) {
            assertEquals(Failure.LOGIN_WALL, e.failure)
        }
    }

    @Test fun discoveryAllowsASuccessfulPageWithNoPostLinks() {
        val source = "https://www.facebook.com/share/1DL8TpGPcb/"
        val links = PostInspector.discover(source) { HtmlPage("<html/>", source) }
        assertTrue(links.isEmpty())
    }

    @Test fun timelineKeepsTheSourceHostAndUnderstandsPeopleUrls() {
        val source = "https://web.facebook.com/people/Mayarshop"
        assertEquals(
            listOf(
                "https://web.facebook.com/Mayarshop/posts",
                "https://web.facebook.com/Mayarshop",
                source),
            PostInspector.timelineCandidates(source))
    }

    @Test fun readsCaptionsFromStandardDescriptionMetadata() {
        val result = PostInspector.meta("<meta name='description' content='Solo Leveling : 60'>")
        assertEquals("Solo Leveling : 60", result.description)
    }

    @Test fun collectsVisibleAndJsonLdCaptionCandidates() {
        val result = PostInspector.meta("""
            <meta property='og:title' content='عمل عربي'>
            <div dir='auto'>الفصل ١٢</div>
            <script type='application/ld+json'>{"@type":"SocialMediaPosting","articleBody":"عمل عربي : 13"}</script>
        """)
        assertTrue(result.captionCandidates.contains("الفصل ١٢"))
        assertTrue(result.captionCandidates.contains("عمل عربي : 13"))
    }
}
