package com.freedata.reader

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Covers the storage layer the old suite never touched: page replacement, progress retention,
 * cascade deletes and the series grouping the whole UI depends on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StoreTest {

    private lateinit var store: Store
    private val page = "https://www.facebook.com/page/posts/1"
    private val page2 = "https://www.facebook.com/page/posts/2"

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("reader.db")
        store = Store(app)
    }

    @After fun tearDown() { store.close() }

    private fun addChapter(series: String = "Solo Leveling", number: String = "60", post: String = page) =
        store.addChapter(series, number, "https://www.facebook.com/page", post, guessed = true)

    @Test fun chapterInsertIsIdempotentAndReportsOnlyNewRows() {
        assertTrue(addChapter())
        assertFalse(addChapter())                 // same (source, post)
        assertTrue(addChapter(number = "61", post = page2))
        assertEquals(1, store.series().size)
        assertEquals(2, store.series().first().chapterCount)
    }

    @Test fun arabicVariantSeriesLandOnOneRow() {
        store.addChapter("الفتى المشاغب", "1", "https://www.facebook.com/a", "https://www.facebook.com/a/posts/1")
        store.addChapter("الفتي المشاغب", "2", "https://www.facebook.com/b", "https://www.facebook.com/b/posts/2")
        val all = store.series()
        assertEquals("variants must not fork the library", 1, all.size)
        assertEquals(2, all.first().chapterCount)
    }

    /** The regression: reordering or deleting a page used to throw the reader back to page 1. */
    @Test fun replacingPagesKeepsTheReadingPositionClamped() {
        addChapter()
        val chapter = store.seriesDetail(store.series().first().id)!!.chapters.first()
        store.savePages(chapter.id, (1..10).map { "content://p/$it" }, partial = false)
        store.saveProgress(chapter.id, 7)
        assertEquals(7, store.chapter(chapter.id)!!.lastPage)

        store.savePages(chapter.id, (1..4).map { "content://q/$it" }, partial = false)
        assertEquals("clamped to the new last index", 3, store.chapter(chapter.id)!!.lastPage)
        assertEquals(4, store.pages(chapter.id).size)
    }

    @Test fun readingMarksTheChapterReadAndCountsProgress() {
        addChapter(); addChapter(number = "61", post = page2)
        val detail = store.seriesDetail(store.series().first().id)!!
        store.saveProgress(detail.chapters[0].id, 3)
        val refreshed = store.series().first()
        assertEquals(1, refreshed.readCount)
        assertEquals(1, refreshed.unread)
        assertEquals(0.5f, refreshed.progress, 0.01f)
    }

    @Test fun deletingAChapterCascadesItsPages() {
        addChapter()
        val chapter = store.seriesDetail(store.series().first().id)!!.chapters.first()
        store.savePages(chapter.id, listOf("content://a", "content://b"), partial = false)
        assertEquals(2, store.pages(chapter.id).size)
        store.removeChapter(chapter.id)
        assertNull(store.chapter(chapter.id))
        assertEquals(0, store.pages(chapter.id).size)
    }

    @Test fun removingASeriesRemovesEveryAlternativeInIt() {
        addChapter()
        // A second *page* publishing the same chapter is a genuine alternative and is kept.
        store.addChapter("Solo Leveling", "60", "https://www.facebook.com/other",
            "https://www.facebook.com/other/posts/9", guessed = true)
        val id = store.series().first().id
        val chapters = store.seriesDetail(id)!!.chapters
        assertEquals(2, chapters.size)
        assertEquals("both are chapter 60, not two chapters", setOf("60"), chapters.map { it.number }.toSet())
        assertEquals("but the series counts it once", 1, store.series().first().chapterCount)
        store.removeSeries(id)
        assertTrue(store.series().isEmpty())
    }

    @Test fun theSamePageReuploadingAChapterRefreshesItsLinkInsteadOfDuplicating() {
        addChapter(number = "60", post = "https://www.facebook.com/page/posts/1")
        // Same page, same chapter, different post id: a re-upload, not a new chapter.
        assertFalse(addChapter(number = "60", post = "https://www.facebook.com/page/posts/2"))
        val detail = store.seriesDetail(store.series().first().id)!!
        assertEquals(1, detail.chapters.size)
        assertEquals("the link was refreshed to the newer post", "https://www.facebook.com/page/posts/2",
            detail.chapters.single().post)
    }

    @Test fun chaptersAreOrderedNumericallyNotLexically() {
        listOf("9", "10", "2.5", "100", "1").forEachIndexed { i, n ->
            store.addChapter("Solo Leveling", n, "https://www.facebook.com/p$i", "https://www.facebook.com/p$i/posts/$i")
        }
        val chapters = store.seriesDetail(store.series().first().id)!!.chapters.map { it.number }
        assertEquals(listOf("1", "2.5", "9", "10", "100"), chapters)
        assertEquals("100", store.series().first().latestChapter)
    }

    @Test fun nextChapterSkipsBackwardsAndStopsAtTheEnd() {
        addChapter(number = "1", post = "https://www.facebook.com/x/posts/1")
        addChapter(number = "2", post = "https://www.facebook.com/x/posts/2")
        val seriesId = store.series().first().id
        val first = store.seriesDetail(seriesId)!!.chapters.first()
        assertEquals("2", store.nextChapter(seriesId, first.number)!!.number)
        assertNull(store.nextChapter(seriesId, "2"))
    }

    @Test fun enrichementNeverOverwritesExistingMetadata() {
        store.addChapter("Solo Leveling", "1", "https://www.facebook.com/x", "https://www.facebook.com/x/posts/1")
        val key = store.series().first().key
        store.enrichSeries(key, "first description", "https://scontent.fbcdn.net/a.jpg")
        assertEquals("first description", store.series().first().description)
        store.enrichSeries(key, "second description", "https://scontent.fbcdn.net/b.jpg")
        assertEquals("first description", store.series().first().description)
    }

    @Test fun renamedSeriesThatCollidesWithAnotherIsRejected() {
        store.addChapter("Solo Leveling", "1", "https://www.facebook.com/x", "https://www.facebook.com/x/posts/1")
        store.addChapter("Solo Leveling Ragnarok", "1", "https://www.facebook.com/y", "https://www.facebook.com/y/posts/2")
        val solo = store.series().first { it.title == "Solo Leveling" }
        assertFalse(store.renameSeries(solo.id, "Solo Leveling Ragnarok"))
    }

    @Test fun rejectedInputDoesNotCreateRows() {
        assertFalse(store.addChapter("Solo Leveling", "not a number", "https://www.facebook.com/x", "https://www.facebook.com/x/posts/1"))
        assertFalse(store.addChapter("Solo Leveling", "1", "http://insecure.example", "https://www.facebook.com/x/posts/1"))
        assertFalse(store.addChapter("", "1", "https://www.facebook.com/x", "https://www.facebook.com/x/posts/1"))
        assertTrue(store.series().isEmpty())
    }

    @Test fun invalidPageListIsRefused() {
        addChapter()
        val id = store.seriesDetail(store.series().first().id)!!.chapters.first().id
        var threw = false
        try { store.savePages(id, listOf("file:///etc/passwd"), partial = false) }
        catch (_: IllegalArgumentException) { threw = true }
        assertTrue(threw)
        assertEquals(0, store.pages(id).size)
    }

    @Test fun sourcesAreValidatedAndCapped() {
        assertTrue(store.addSource("https://www.facebook.com/share/abc"))
        assertFalse("duplicate source", store.addSource("https://www.facebook.com/share/abc"))
        assertFalse("non-facebook", store.addSource("https://example.com/x"))
        assertEquals(1, store.sources().size)
    }
}
