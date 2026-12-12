package com.freedata.reader

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Facebook has thousands of series. A first launch must not try to pull them all, and a series
 * that has been added must never be re-imported — only topped up with new chapters.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BatchDiscoveryTest {

    private lateinit var store: Store
    private val app = RuntimeEnvironment.getApplication()
    private val page = "https://www.facebook.com/page"

    @Before fun setUp() {
        app.deleteDatabase("reader.db")
        store = Store(app)
        store.addSource(page)
    }

    @After fun tearDown() { store.close() }

    /** Meta(title, description, image): Scanner reads the series/chapter caption from description. */
    private fun metaFor(caption: String) = PostInspector.Meta("Page", caption, "")

    /** 40 different series, all on one page. One pass must only take a batch of them. */
    @Test fun onePassOnlyTakesTheBatchNotEverything() {
        val links = (1..40).map { "$page/posts/$it" }
        val report = Scanner.run(
            store, listOf(page),
            options = Scanner.Options(newSeriesBudget = 10),
            discover = { links },
            meta = { link ->
                val n = link.substringAfterLast('/')
                metaFor("Series $n : 1")
            })

        assertEquals("only the batch was added", 10, report.newSeries)
        assertEquals(10, store.series().size)
        assertTrue("the pass knows it stopped early", report.batchFull)
    }

    /** Second pass continues where the batch stopped, and does not re-add what it already has. */
    @Test fun theNextPassContinuesTheBatchWithoutDuplicates() {
        val links = (1..40).map { "$page/posts/$it" }
        fun run() = Scanner.run(
            store, listOf(page),
            options = Scanner.Options(newSeriesBudget = 10),
            discover = { links },
            meta = { link -> metaFor("Series ${link.substringAfterLast('/')} : 1") })

        run()
        assertEquals("first pass took one batch", 10, store.series().size)
        store.resetChecks(page) // a fresh window, as if a later pass
        run()
        assertEquals("second pass moves on to the next ten", 20, store.series().size)
        // The ten from pass one were seen again and must not have been duplicated.
        assertEquals("no series duplicated", 20, store.series().map { it.key }.distinct().size)
        assertEquals("no chapter duplicated", 20, store.series().sumOf { it.chapterCount })
    }

    /** A series already in the library keeps receiving chapters even when the batch is full. */
    @Test fun knownSeriesStillGetNewChaptersWhenTheBatchIsFull() {
        // Pre-existing series with one chapter.
        store.addChapter("Solo Leveling", "1", page, "$page/posts/old1", guessed = true)

        val links = listOf("$page/posts/new") + (1..20).map { "$page/posts/$it" }
        val report = Scanner.run(
            store, listOf(page),
            options = Scanner.Options(newSeriesBudget = 3),
            discover = { links },
            meta = { link ->
                // Same page, so reusing the page's own URL keeps source_key stable.
                if (link.endsWith("/new")) metaFor("Solo Leveling : 2")
                else metaFor("Filler ${link.substringAfterLast('/')} : 1")
            })

        val solo = store.series().first { it.title == "Solo Leveling" }
        assertEquals("the known series got its update", 2, solo.chapterCount)
        assertTrue("and new series were capped", report.newSeries <= 3)
    }

    @Test fun aFreshLibraryIsPopulatedButNotFlooded() {
        val links = (1..100).map { "$page/posts/$it" }
        Scanner.run(store, listOf(page),
            options = Scanner.Options(newSeriesBudget = 10),
            discover = { links },
            meta = { link -> metaFor("Series ${link.substringAfterLast('/')} : 1") })
        assertEquals(10, store.series().size)
    }

    @Test fun theBatchSettingIsClampedAndPersists() {
        val prefs = app.getSharedPreferences("sync", 0)
        DiscoverQueue.setBatchSize(prefs, 0)
        assertEquals("never zero, or discovery would stall", 1, DiscoverQueue.batchSize(prefs))
        DiscoverQueue.setBatchSize(prefs, 9999)
        assertEquals("never absurd", 50, DiscoverQueue.batchSize(prefs))
        DiscoverQueue.setBatchSize(prefs, 10)
        assertEquals(10, DiscoverQueue.batchSize(prefs))
        assertEquals(10, app.getSharedPreferences("sync", 0).getInt(DiscoverQueue.KEY_BATCH, -1))
    }

    /** A series that is already known is not re-added, whichever page posted it. */
    @Test fun aKnownSeriesFromAnotherPageMergesInsteadOfDuplicating() {
        store.addChapter("Solo Leveling", "1", page, "$page/posts/1", guessed = true)
        val other = "https://www.facebook.com/other"
        store.addSource(other)
        Scanner.run(store, listOf(other),
            discover = { listOf("$other/posts/9") },
            meta = { metaFor("Solo Leveling : 2") })

        assertEquals("still one Solo Leveling", 1, store.series().size)
        assertEquals(2, store.series().first().chapterCount)
    }
}
