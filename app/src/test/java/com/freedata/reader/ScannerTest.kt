package com.freedata.reader

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Discovery is driven through injected fakes, so the scan logic is testable without a network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ScannerTest {

    private lateinit var store: Store
    private val pageA = "https://www.facebook.com/alpha"
    private val pageB = "https://www.facebook.com/beta"

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("reader.db")
        store = Store(app)
        store.addSource(pageA)
        store.addSource(pageB)
    }

    @After fun tearDown() { store.close() }

    private fun meta(title: String?, desc: String?, cover: String? = "https://scontent.fbcdn.net/c.jpg") =
        PostInspector.Meta(title, desc, cover)

    @Test fun filesEveryRecognisedChapterUnderItsSeriesWithCover() {
        val discover: (String) -> List<String> = { source ->
            if (source == pageA) listOf("$pageA/posts/1", "$pageA/posts/2", "$pageA/posts/3") else emptyList()
        }
        val meta: (String) -> PostInspector.Meta = { link ->
            when {
                link.endsWith("/1") -> meta("Alpha Page", "Solo Leveling : 1")
                link.endsWith("/2") -> meta("Alpha Page", "Solo Leveling : 2")
                else -> meta("Alpha Page", "Solo Leveling : 3")
            }
        }
        val report = Scanner.run(store, listOf(pageA), discover = discover, meta = meta)

        assertEquals(3, report.added)
        assertEquals(1, report.series)
        val series = store.series().single()
        assertEquals(3, series.chapterCount)
        assertEquals("3", series.latestChapter)
        assertEquals("a cover is attached from the post", true, series.cover?.contains("fbcdn.net"))
    }

    @Test fun someSeriesFromDifferentSourcesMergeInsteadOfForking() {
        store.addChapter("Solo Leveling", "1", pageA, "$pageA/posts/1", guessed = true)
        val discover: (String) -> List<String> = { listOf("$pageB/posts/9") }
        val meta: (String) -> PostInspector.Meta = { meta("Beta", "Solo Leveling : 2") }
        Scanner.run(store, listOf(pageB), discover = discover, meta = meta)
        assertEquals(1, store.series().size)
        assertEquals(2, store.series().single().chapterCount)
    }

    @Test fun arabicCaptionsFromTwoSourcesMergeIntoOneSeries() {
        store.addChapter("الفتى المشاغب", "1", pageA, "$pageA/posts/1", guessed = true)
        val discover: (String) -> List<String> = { listOf("$pageB/posts/2") }
        val meta: (String) -> PostInspector.Meta = { meta("بيتا", "الفتي المشاغب : ٢") }
        Scanner.run(store, listOf(pageB), discover = discover, meta = meta)
        assertEquals(1, store.series().size)
        assertEquals(2, store.series().single().chapterCount)
    }

    @Test fun unavailableSourceIsCountedButNeverTreatedAsEmpty() {
        val report = Scanner.run(store, listOf(pageA), discover = { emptyList() }, meta = { error("not called") })
        assertEquals(1, report.unavailable)
        assertEquals(0, report.added)
        assertTrue(store.series().isEmpty())
    }

    @Test fun aSourceThatThrowsDoesNotAbortTheWholeScan() {
        store.addSource("https://www.facebook.com/gamma")
        val discover: (String) -> List<String> = { source ->
            if (source == pageA) error("network down") else listOf("$pageB/posts/5")
        }
        val report = Scanner.run(store, listOf(pageA, pageB), discover = discover,
            meta = { meta("Beta", "Solo Leveling : 5") })
        assertEquals(1, report.added)
        assertEquals(1, report.unavailable)
    }

    /** A post that keeps failing must not be re-fetched on every single scan. */
    @Test fun failingPostsAreMarkedCheckedAndNotRetried() {
        var calls = 0
        val discover: (String) -> List<String> = { listOf("$pageA/posts/1") }
        val meta: (String) -> PostInspector.Meta = { calls++; error("rate limited") }
        Scanner.run(store, listOf(pageA), discover = discover, meta = meta)
        assertEquals(1, calls)
        val second = Scanner.run(store, listOf(pageA), discover = discover, meta = meta)
        assertEquals("the failure was already recorded", 0, second.postsInspected)
    }

    /**
     * A Page's own title must never be mistaken for a chapter heading. The page-level metadata
     * pass may still create the series row (so a cover exists), but it must not invent chapters.
     */
    @Test fun aPageTitleNeverBecomesAChapter() {
        val discover: (String) -> List<String> = { listOf("$pageA/posts/1") }
        val meta: (String) -> PostInspector.Meta = { meta("Alpha Page", "no chapter caption here") }
        Scanner.run(store, listOf(pageA), discover = discover, meta = meta)
        assertTrue("no fabricated chapters", store.series().all { it.chapterCount == 0 })
    }

    /** One rate-limited post means the whole source is in trouble and should be abandoned. */
    @Test fun aRateLimitedPostStopsTheSourceInsteadOfHammeringIt() {
        var inspected = 0
        val discover: (String) -> List<String> = { (1..10).map { "$pageA/posts/$it" } }
        val meta: (String) -> PostInspector.Meta = { inspected++; throw FetchFailure(Failure.RATE_LIMITED, "429") }
        val report = Scanner.run(store, listOf(pageA), discover = discover, meta = meta)
        assertEquals("must stop after the first refusal", 1, inspected)
        assertEquals(Failure.RATE_LIMITED, report.results.single().failure)
    }

    @Test fun aBlockedSourceIsReportedAsSuch() {
        val report = Scanner.run(store, listOf(pageA),
            discover = { throw FetchFailure(Failure.BLOCKED, "403") },
            meta = { error("not reached") })
        assertEquals(Failure.BLOCKED, report.results.single().failure)
        assertEquals(1, report.unavailable)
    }

    @Test fun scanStopsAtTheConfiguredSourceAndPostCaps() {
        repeat(5) { i -> store.addSource("https://www.facebook.com/s$i") }
        val seen = mutableListOf<String>()
        val discover: (String) -> List<String> = { source ->
            seen += source
            (1..50).map { "$source/posts/$it" }
        }
        val report = Scanner.run(store, listOf(pageA, pageB), options = Scanner.Options(maxSources = 1, maxPostsPerSource = 3),
            discover = discover, meta = { meta("S", "Solo Leveling : 1") })
        assertEquals(1, seen.size)
        assertEquals(3, report.postsInspected)
    }

    @Test fun progressIsReportedDuringTheRun() {
        val states = mutableListOf<ScanState>()
        Scanner.run(store, listOf(pageA),
            discover = { listOf("$pageA/posts/1") },
            meta = { meta("Alpha", "Solo Leveling : 1") },
            onProgress = { states += it })
        assertTrue("progress published", states.size >= 2)
        assertTrue("finished flag set", states.last().finished)
        assertFalse("not left running", states.last().running)
    }

    /** A source removed while the scan is queued must not keep being crawled. */
    @Test fun sourceRemovedBeforeTheScanIsSkipped() {
        store.removeSource(pageB)
        var called = false
        Scanner.run(store, listOf(pageB), discover = { called = true; emptyList() }, meta = { error("no") })
        assertFalse(called)
    }

    @Test fun numberOnlyCaptionUsesThePublicPageTitle() {
        val report = Scanner.run(
            store, listOf(pageA),
            discover = { listOf("$pageA/posts/12") },
            meta = { PostInspector.Meta("عمل عربي", "١٢", null) })
        assertEquals(1, report.added)
        assertEquals("عمل عربي", store.series().single().title)
        assertEquals("12", store.series().single().latestChapter)
    }
}
