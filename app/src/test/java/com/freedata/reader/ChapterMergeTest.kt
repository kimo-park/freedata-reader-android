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

/**
 * The situation this file exists for: five pages post "Solo Leveling". One has all 60 chapters,
 * one has 50, one has 3. The library must show *one* Solo Leveling with 60 chapters, each chapter
 * listing the pages that have it — not five near-identical series.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChapterMergeTest {

    private lateinit var store: Store
    private val app = RuntimeEnvironment.getApplication()
    private val complete = "https://www.facebook.com/complete"
    private val partial = "https://www.facebook.com/partial"
    private val tiny = "https://www.facebook.com/tiny"

    @Before fun setUp() {
        app.deleteDatabase("reader.db")
        store = Store(app)
        listOf(complete, partial, tiny).forEach { store.addSource(it) }
    }

    @After fun tearDown() { store.close() }

    private fun add(page: String, number: String, series: String = "Solo Leveling") =
        store.addChapter(series, number, page, "$page/posts/$number")

    @Test fun pagesWithDifferentCoverageShareOneSeries() {
        (1..60).forEach { add(complete, it.toString()) }   // all 60
        (1..50).forEach { add(partial, it.toString()) }     // 50
        (1..3).forEach { add(tiny, it.toString()) }         // 3

        val all = store.series()
        assertEquals("one series, not three", 1, all.size)
        assertEquals("union of every page's chapters", 60, all.first().chapterCount)
    }

    @Test fun eachChapterListsEveryPageThatHasIt() {
        (1..60).forEach { add(complete, it.toString()) }
        (1..50).forEach { add(partial, it.toString()) }
        (1..3).forEach { add(tiny, it.toString()) }

        val detail = store.seriesDetail(store.series().first().id)!!
        val groups = detail.groups
        assertEquals(60, groups.size)

        assertEquals("chapter 1 is on all three pages", 3, groups.first { it.number == "1" }.alternatives.size)
        assertEquals("chapter 30 is on two pages", 2, groups.first { it.number == "30" }.alternatives.size)
        assertEquals("chapter 60 is only on the complete page", 1, groups.first { it.number == "60" }.alternatives.size)
    }

    /** The same page must not be able to add the same chapter twice. */
    @Test fun onePagePostingTheSameChapterTwiceStaysOneRow() {
        assertTrue(add(complete, "60"))
        assertFalse("same page, same chapter", add(complete, "60"))

        // A different link for the same post (the ?ref= tracking parameter).
        val again = store.addChapter("Solo Leveling", "60", complete,
            "$complete/posts/60?ref=share")
        assertFalse(again)
        assertEquals(1, store.seriesDetail(store.series().first().id)!!.chapters.size)
    }

    @Test fun groupAndProfileLinksOfTheSamePageCollapse() {
        // /groups/g/posts/1 and /groups/g/posts/1?ref=x are the same chapter from the same group.
        store.addChapter("Solo Leveling", "1", "https://www.facebook.com/groups/g",
            "https://www.facebook.com/groups/g/posts/1")
        store.addChapter("Solo Leveling", "1", "https://www.facebook.com/groups/g",
            "https://www.facebook.com/groups/g/posts/1?ref=bookmark")
        val detail = store.seriesDetail(store.series().first().id)!!
        assertEquals(1, detail.chapters.size)
    }

    /** The reader should prefer the alternative that actually has pages downloaded. */
    @Test fun bestAlternativePrefersDownloadedPagesOverPageCount() {
        add(complete, "60")
        add(partial, "60")
        val detail = store.seriesDetail(store.series().first().id)!!
        val group = detail.groups.first { it.number == "60" }

        // Nothing downloaded yet: order is by source, deterministically.
        assertEquals(2, group.alternatives.size)
        assertFalse(group.hasPages)

        // Download into the "partial" one only.
        val partialChapter = group.alternatives.first { it.source == partial }
        store.savePages(partialChapter.id, listOf("content://a", "content://b"), partial = false)

        val refreshed = store.seriesDetail(store.series().first().id)!!
            .groups.first { it.number == "60" }
        assertTrue(refreshed.hasPages)
        assertEquals("the downloaded alternative wins", partial, refreshed.best.source)
        assertEquals(2, refreshed.best.pageCount)
    }

    @Test fun aDownloadedChapterIsPreferredEvenIfAnotherHasMoreMetadata() {
        add(complete, "5")
        add(tiny, "5")
        val group = store.seriesDetail(store.series().first().id)!!.groups.first()
        store.savePages(group.alternatives.first { it.source == tiny }.id,
            listOf("content://x"), partial = true)
        val refreshed = store.seriesDetail(store.series().first().id)!!.groups.first()
        assertEquals(tiny, refreshed.best.source)
    }

    @Test fun readingOneAlternativeCountsTheChapterAsRead() {
        add(complete, "10")
        add(partial, "10")
        val group = store.seriesDetail(store.series().first().id)!!.groups.first()
        assertFalse(group.anyRead)

        store.markRead(group.alternatives.first().id, true)
        val refreshed = store.seriesDetail(store.series().first().id)!!.groups.first()
        assertTrue("one source read is enough", refreshed.anyRead)
    }

    @Test fun chaptersGroupInNumericOrderNotLexical() {
        listOf("9", "10", "100", "2").forEach { add(complete, it) }
        val numbers = store.seriesDetail(store.series().first().id)!!.groups.map { it.number }
        assertEquals(listOf("2", "9", "10", "100"), numbers)
    }

    @Test fun duplicateRowsFromBeforeTheIdentityColumnsAreMerged() {
        // Simulate a v9 library: two rows for the same chapter and page, empty identity columns.
        val db = store.writableDatabase
        // This fixture deliberately creates pre-v10 duplicates, before the identity index existed.
        db.execSQL("DROP INDEX IF EXISTS chapter_identity")
        db.execSQL("INSERT INTO series(title,key) VALUES('Bleach','bleach')")
        val sid = db.rawQuery("SELECT id FROM series WHERE key='bleach'", null).use {
            it.moveToFirst(); it.getLong(0)
        }
        db.execSQL("INSERT INTO catalog_versions(series_id,number,source,post,source_key,post_key,read) " +
            "VALUES(?,?,?,?,?,?,?)", arrayOf<Any>(sid, "1", complete, "$complete/posts/1", "facebook.com/complete", "k1", 1))
        db.execSQL("INSERT INTO catalog_versions(series_id,number,source,post,source_key,post_key) " +
            "VALUES(?,?,?,?,?,?)", arrayOf<Any>(sid, "1", complete, "$complete/posts/1b", "facebook.com/complete", "k2"))

        assertEquals("one duplicate group", 1, store.mergeDuplicateChapters())
        val groups = store.seriesDetail(sid)!!.groups
        assertEquals(1, groups.size)
        assertEquals(1, groups.first().alternatives.size)
        assertTrue("the read flag survived", groups.first().anyRead)
    }

    @Test fun mergingIsIdempotent() {
        add(complete, "1")
        add(partial, "1")
        assertEquals(0, store.mergeDuplicateChapters())
        assertEquals(0, store.mergeDuplicateChapters())
        assertEquals(2, store.seriesDetail(store.series().first().id)!!.chapters.size)
    }

    @Test fun differentSeriesStaySeparateEvenFromTheSamePage() {
        add(complete, "1", "Solo Leveling")
        store.addChapter("Bleach", "1", complete, "$complete/posts/bleach-1")
        assertEquals(2, store.series().size)
        assertEquals(1, store.seriesDetail(store.series().first { it.title == "Bleach" }.id)!!.chapters.size)
    }

    @Test fun arabicVariantsOfTheSameSeriesMergeAcrossPages() {
        store.addChapter("الفتى المشاغب", "1", complete, "$complete/posts/1")
        store.addChapter("الفتي المشاغب", "2", partial, "$partial/posts/2")
        assertEquals(1, store.series().size)
        assertEquals(2, store.series().first().chapterCount)
    }
}
