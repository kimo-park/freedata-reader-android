package com.freedata.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every wall the scanner can hit has to be named, because the name decides how long the app
 * waits before trying again. An unclassified failure is how an app ends up hammering Facebook.
 */
class FailureClassificationTest {

    @Test fun loginRedirectsAreRecognised() {
        listOf(
            "https://www.facebook.com/login/?next=x",
            "https://m.facebook.com/login.php",
            "https://www.facebook.com/checkpoint/123",
            "https://www.facebook.com/consent/?x",
        ).forEach { assertTrue("should be a wall: $it", PostInspector.isLoginUrl(it)) }
    }

    @Test fun ordinaryPostUrlsAreNotLoginRedirects() {
        listOf(
            "https://www.facebook.com/somepage/posts/123",
            "https://www.facebook.com/groups/g/posts/9",
            "https://www.facebook.com/somepage",
        ).forEach { assertFalse("must not be treated as a wall: $it", PostInspector.isLoginUrl(it)) }
    }

    @Test fun loginInterstitialsAreDetectedInHtml() {
        assertTrue(PostInspector.looksLikeLoginWall("<html><body>You must log in to continue.</body></html>"))
        assertTrue(PostInspector.looksLikeLoginWall("<div>This content isn't available right now</div>"))
        assertTrue(PostInspector.looksLikeLoginWall("<form id=\"login_form\"></form>"))
    }

    @Test fun normalPostHtmlIsNotALoginWall() {
        val real = """<html><head><meta property="og:title" content="Publisher">
            <meta property="og:description" content="Solo Leveling : 60"></head></html>"""
        assertFalse(PostInspector.looksLikeLoginWall(real))
        // A large page that mentions logging in is still a real page.
        val big = "<html>" + "x".repeat(500_000) + "log in to continue</html>"
        assertFalse(PostInspector.looksLikeLoginWall(big))
    }

    @Test fun fetchFailureCarriesItsKind() {
        val e = FetchFailure(Failure.RATE_LIMITED, "429")
        assertTrue(e is Exception)
        assertTrue(e.failure == Failure.RATE_LIMITED)
    }

    @Test fun fetchFailureCarriesRetryHint() {
        val e = FetchFailure(Failure.RATE_LIMITED, "429", retryAfterMs = 30_000L)
        assertTrue(e.retryAfterMs == 30_000L)
    }

    @Test fun htmlPageCarriesRetryHint() {
        assertTrue(HtmlPage("<html/>", "https://www.facebook.com/x").retryAfterMs == null)
        assertTrue(HtmlPage("<html/>", "https://www.facebook.com/x", 30_000L).retryAfterMs == 30_000L)
    }
}
