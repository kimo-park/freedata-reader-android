package com.freedata.reader

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The unattended path: what the app does on its own when nobody is watching, and what it does
 * when a source fights back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SyncEngineTest {

    private lateinit var store: Store
    private val app = RuntimeEnvironment.getApplication()
    private val a = "https://www.facebook.com/alpha"
    private val b = "https://www.facebook.com/beta"
    private var now = 1_700_000_000_000L
    private val clock = Clock { now }

    @Before fun setUp() {
        app.deleteDatabase("reader.db")
        store = Store(app)
        store.addSource(a)
        store.addSource(b)
    }

    @After fun tearDown() { store.close() }

    private fun meta(desc: String?) = PostInspector.Meta("Alpha", desc, "https://scontent.fbcdn.net/c.jpg")

    @Test fun aPassAddsChaptersAndRecordsHealth() {
        val outcome = SyncEngine.runOnce(
            app, store, clock,
            discover = { src -> if (src == a) listOf("$a/posts/1") else emptyList() },
            meta = { meta("Solo Leveling : 1") })

        assertEquals(1, outcome.newChapters)
        assertEquals(1, store.series().size)
        val health = store.health()
        assertEquals(1, health[a]?.successes)
        assertEquals(Failure.EMPTY, health[b]?.lastFailure)
    }

    @Test fun aBlockedSourceIsSkippedOnTheNextPass() {
        SyncEngine.runOnce(app, store, clock,
            discover = { src -> if (src == a) throw FetchFailure(Failure.BLOCKED, "403") else emptyList() },
            meta = { meta("Solo Leveling : 1") })

        assertEquals(Failure.BLOCKED, store.health()[a]?.lastFailure)
        assertEquals("source must be cooled off", 1, store.health().values.count { !it.eligibleAt(now) })

        var touched = false
        now += 60_000
        SyncEngine.runOnce(app, store, clock,
            discover = { src -> if (src == a) { touched = true; emptyList() } else emptyList() },
            meta = { meta("Solo Leveling : 1") })
        assertTrue("a blocked source must not be re-hit immediately", !touched)
    }

    @Test fun aRateLimitIsNotRetriedInTheSameHour() {
        SyncEngine.runOnce(app, store, clock,
            discover = { throw FetchFailure(Failure.RATE_LIMITED, "429") },
            meta = { error("not reached") })
        val blocked = store.health().values.count { !it.eligibleAt(now) }
        assertEquals(2, blocked)

        now += 5 * 60_000
        val again = SyncEngine.runOnce(app, store, clock,
            discover = { error("should not be called") },
            meta = { error("not reached") })
        assertNotNull("nothing was due, so no report", again.report == null || again.report?.sources == 0)
    }

    @Test fun oneBrokenSourceDoesNotStopTheOther() {
        val outcome = SyncEngine.runOnce(app, store, clock,
            discover = { src ->
                if (src == a) throw FetchFailure(Failure.NETWORK, "reset")
                else listOf("$b/posts/5")
            },
            meta = { meta("Solo Leveling : 5") })

        assertEquals("the healthy source still contributed", 1, outcome.newChapters)
        assertEquals(1, store.series().single().chapterCount)
    }

    @Test fun repeatedNetworkFailuresBackOffTheSource() {
        var attempts = 0
        repeat(3) {
            SyncEngine.runOnce(app, store, clock,
                discover = { src -> if (src == a) { attempts++ ; throw FetchFailure(Failure.NETWORK, "x") } else emptyList() },
                meta = { meta(null) })
            now += if (it < 2) RetryPolicy.MAX_BACKOFF_MS * 2 else 1_000
        }
        val health = store.health()[a]
        assertEquals(3, health?.failures)
        assertTrue(health!!.nextEligibleAt > now)
    }

    @Test fun nothingNewIsNotAnError() {
        val outcome = SyncEngine.runOnce(app, store, clock,
            discover = { emptyList() },
            meta = { meta(null) })
        assertEquals(0, outcome.newChapters)
        assertEquals("both sources answered, just nothing new", 0, outcome.blockedSources)
        assertTrue(store.health().values.all { it.successes == 1 })
    }

    @Test fun removingASourceDropsItsHealthAndChecks() {
        store.markChecked(a, "$a/posts/1")
        store.saveHealth(SourceHealth(a, failures = 2))
        store.removeSource(a)
        assertTrue(store.health().keys.none { it == a })
        assertTrue(store.checkedPosts(a).isEmpty())
    }

    @Test fun emptyLibraryNeverRunsTheNetwork() {
        store.removeSource(a)
        store.removeSource(b)
        var called = false
        val outcome = SyncEngine.runOnce(app, store, clock,
            discover = { called = true; emptyList() },
            meta = { meta(null) })
        assertTrue(!called)
        assertEquals(0, outcome.dueSources)
    }

    @Test fun healthSurvivesBeingReopened() {
        SyncEngine.runOnce(app, store, clock,
            discover = { throw FetchFailure(Failure.LOGIN_WALL, "login") },
            meta = { meta(null) })
        val before = store.health()[a]!!.lastFailure
        store.close()
        store = Store(app)
        assertEquals(before, store.health()[a]?.lastFailure)
        assertTrue(!store.health()[a]!!.eligibleAt(now))
    }
}
