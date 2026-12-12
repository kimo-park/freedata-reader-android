package com.freedata.reader

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SourceSyncTest {
    @Test fun joinsChaptersFromMultipleSourcesAndDoesNotReimport() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("reader.db")
        val store = ChapterStore(app)
        val a = "https://www.facebook.com/first"; val b = "https://www.facebook.com/second"
        val p1 = "https://www.facebook.com/first/posts/1"; val p2 = "https://www.facebook.com/second/posts/2"
        store.addSource(a); store.addSource(b)
        val discover: (String) -> List<String> = { if (it == a) listOf(p1, p1) else listOf(p2) }
        val inspect: (String) -> PostPreview = { PostPreview(null, "Solo Leveling - Chapter 60", true) }
        val first = SourceSync.run(store, listOf(a,b), discover, inspect)
        assertEquals(2, first.added); assertEquals(2, first.links)
        val versions = store.versions()
        assertEquals(2, versions.size); assertEquals(versions[0].seriesKey, versions[1].seriesKey)
        assertEquals("60", versions[0].chapter); assertNotEquals(versions[0].source, versions[1].source)
        val second = SourceSync.run(store, listOf(a,b), discover, inspect)
        assertEquals(0, second.links); assertEquals(0, second.added)
        store.close()
    }
    @Test fun inaccessibleFeedIsReportedNotAssumedEmpty() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("reader.db")
        val store = ChapterStore(app)
        val source = "https://www.facebook.com/unknown"; store.addSource(source)
        val result = SourceSync.run(store, listOf(source), { emptyList() }, { error("not called") })
        assertEquals(1, result.unavailable); assertEquals(0, result.added)
        store.close()
    }
}
