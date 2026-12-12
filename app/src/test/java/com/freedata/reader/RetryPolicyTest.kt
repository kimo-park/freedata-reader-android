package com.freedata.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app is meant to run unattended for weeks. These rules are what stop it from either giving
 * up forever or hammering a source into a ban.
 */
class RetryPolicyTest {

    private val now = 1_700_000_000_000L
    private fun healthy(source: String = "https://www.facebook.com/p") = SourceHealth(source)

    @Test fun reachingAPageCountsAsSuccessEvenWithNothingNew() {
        val once = RetryPolicy.apply(healthy(), Failure.EMPTY, now)
        assertEquals(1, once.successes)
        assertEquals(0, once.failures)
        assertTrue("an empty day must not cool the source off", once.eligibleAt(now))
    }

    @Test fun transientFailureBacksOffExponentially() {
        var h = healthy()
        val waits = mutableListOf<Long>()
        repeat(5) { i ->
            h = RetryPolicy.apply(h, Failure.NETWORK, now)
            waits += h.nextEligibleAt - now
        }
        // Each consecutive failure waits at least as long as the one before (after jitter).
        assertTrue("expect growth, got $waits", waits.zipWithNext().all { (a, b) -> b > a / 2 })
        assertTrue("must not exceed the cap", waits.all { it <= RetryPolicy.MAX_BACKOFF_MS * 3 / 2 })
    }

    @Test fun backoffIsCapped() {
        assertEquals(RetryPolicy.MAX_BACKOFF_MS, RetryPolicy.backlogExact(50))
        assertTrue(RetryPolicy.backlog(50) <= (RetryPolicy.MAX_BACKOFF_MS * 1.2).toLong())
    }

    @Test fun aRateLimitParksTheSourceForALongTime() {
        val h = RetryPolicy.apply(healthy(), Failure.RATE_LIMITED, now)
        assertTrue("rate limit must not retry within a minute", h.nextEligibleAt - now >= RetryPolicy.RATE_LIMIT_MS)
        assertFalse(h.eligibleAt(now + 60_000))
    }

    @Test fun retryAfterHeaderIsHonoured() {
        val wait = 10 * 60_000L
        val h = RetryPolicy.apply(healthy(), Failure.RATE_LIMITED, now, retryAfterMs = wait)
        assertEquals("the server's hint beats our 30 minute default", now + wait, h.cooldownUntil)
        assertEquals(now + wait, h.nextEligibleAt)
        assertFalse(h.eligibleAt(now + wait - 1))
        assertTrue(h.eligibleAt(now + wait))
    }

    /** A hostile or broken "Retry-After: 0" must not let the app hammer the source. */
    @Test fun aZeroRetryAfterCannotBypassTheFloor() {
        val h = RetryPolicy.apply(healthy(), Failure.RATE_LIMITED, now, retryAfterMs = 0)
        assertFalse(h.eligibleAt(now + 1000))
        assertTrue(h.nextEligibleAt - now >= RetryPolicy.MIN_RATE_LIMIT_MS)
    }

    @Test fun aRateLimitWithoutAHintUsesTheDefault() {
        val h = RetryPolicy.apply(healthy(), Failure.RATE_LIMITED, now)
        assertEquals(now + RetryPolicy.RATE_LIMIT_MS, h.nextEligibleAt)
    }

    @Test fun loginWallAndBlockAreParkedForHours() {
        val wall = RetryPolicy.apply(healthy(), Failure.LOGIN_WALL, now)
        val blocked = RetryPolicy.apply(healthy(), Failure.BLOCKED, now)
        assertTrue(wall.nextEligibleAt - now >= RetryPolicy.LOGIN_WALL_MS)
        assertTrue(blocked.nextEligibleAt - now >= RetryPolicy.BLOCKED_MS)
        assertTrue(wall.isBlocked)
        assertTrue(blocked.isBlocked)
    }

    @Test fun successResetsEverything() {
        var h = RetryPolicy.apply(healthy(), Failure.BLOCKED, now)
        h = RetryPolicy.apply(h, Failure.NETWORK, now + 1000)
        assertTrue(h.failures > 0)
        h = RetryPolicy.apply(h, Failure.NONE, now + 2000)
        assertEquals(0, h.failures)
        assertEquals(0, h.cooldownUntil)
        assertEquals(Failure.NONE, h.lastFailure)
        assertTrue(h.eligibleAt(now + 2000))
    }

    /** A source that has never produced anything should not be retried forever at full rate. */
    @Test fun neverUsefulSourceGetsALongLeash() {
        var h = healthy("https://www.facebook.com/never")
        repeat(RetryPolicy.STALE_AFTER_FAILURES) {
            h = RetryPolicy.apply(h, Failure.NETWORK, now)
        }
        assertTrue(
            "a source that never worked must back off hard",
            h.nextEligibleAt - now >= RetryPolicy.NEVER_SUCCEEDED_MS)
    }

    @Test fun provenSourceIsNotTreatedAsStale() {
        var h = RetryPolicy.apply(healthy(), Failure.NONE, now)
        repeat(RetryPolicy.STALE_AFTER_FAILURES + 1) {
            h = RetryPolicy.apply(h, Failure.NETWORK, now)
        }
        assertTrue(
            "a source that worked before keeps the normal cap",
            h.nextEligibleAt - now <= RetryPolicy.MAX_BACKOFF_MS * 2)
    }

    @Test fun failureCountNeverOverflows() {
        var h = healthy()
        repeat(1500) { h = RetryPolicy.apply(h, Failure.NETWORK, now) }
        assertTrue(h.failures <= 1000)
        assertTrue("no overflow into a past deadline", h.nextEligibleAt > now)
    }

    @Test fun orderingPrefersUntriedThenProvenThenWaiting() {
        val untried = SourceHealth("untried")
        val proven = SourceHealth("proven", successes = 5, lastAttemptAt = now - 10_000)
        val waiting = SourceHealth("waiting", failures = 3, lastAttemptAt = now - 5000, nextEligibleAt = now + 90_000)
        val order = RetryPolicy.order(listOf(waiting, proven, untried), now).map { it.source }
        assertEquals("untried", order.first())
        assertEquals("waiting", order.last())
    }

    @Test fun aCooledSourceIsNotEligible() {
        val h = RetryPolicy.apply(healthy(), Failure.RATE_LIMITED, now)
        assertFalse(h.eligibleAt(now + 1000))
        assertTrue(h.eligibleAt(h.nextEligibleAt))
    }
}
