package com.freedata.reader

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Real upgrade paths through SQLite, not a re-implementation of the SQL. Two bugs this file
 * exists to prevent: an upgraded library keeping a `chapter` column the library code never
 * reads, and an upgraded library ending up shaped differently from a fresh install.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MigrationTest {

    private val app: Context = RuntimeEnvironment.getApplication()

    @After fun tearDown() { app.deleteDatabase("reader.db") }

    /** Builds a database with the exact schema a given old version shipped. */
    private fun legacy(version: Int): SQLiteDatabase {
        app.deleteDatabase("reader.db")
        val db = SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath("reader.db"), null)
        db.execSQL("CREATE TABLE pages (position INTEGER PRIMARY KEY, uri TEXT NOT NULL)")
        db.execSQL("CREATE TABLE sources (url TEXT PRIMARY KEY NOT NULL)")
        db.execSQL(
            "CREATE TABLE catalog_versions (id INTEGER PRIMARY KEY AUTOINCREMENT, series TEXT NOT NULL, " +
                "series_key TEXT NOT NULL, chapter TEXT NOT NULL, source TEXT NOT NULL, post TEXT NOT NULL, " +
                "UNIQUE(source, post))")
        db.execSQL("CREATE INDEX catalog_chapters ON catalog_versions(series_key, chapter)")
        db.execSQL("CREATE TABLE catalog_pages (version_id INTEGER NOT NULL, position INTEGER NOT NULL, " +
            "uri TEXT NOT NULL, PRIMARY KEY(version_id, position), " +
            "FOREIGN KEY(version_id) REFERENCES catalog_versions(id) ON DELETE CASCADE)")
        if (version >= 4) {
            db.execSQL("CREATE TABLE source_checks (source TEXT NOT NULL, post TEXT NOT NULL, PRIMARY KEY(source, post))")
        }
        if (version >= 5) db.execSQL("ALTER TABLE catalog_versions ADD COLUMN guessed INTEGER NOT NULL DEFAULT 0")
        if (version >= 6) {
            db.execSQL("ALTER TABLE catalog_versions ADD COLUMN partial INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE catalog_versions ADD COLUMN last_page INTEGER NOT NULL DEFAULT 0")
        }
        db.execSQL("INSERT INTO catalog_versions(series,series_key,chapter,source,post) VALUES (?,?,?,?,?)",
            arrayOf<Any>("Solo Leveling", "solo leveling", "60", "https://www.facebook.com/a", "https://www.facebook.com/a/posts/1"))
        db.execSQL("INSERT INTO catalog_versions(series,series_key,chapter,source,post) VALUES (?,?,?,?,?)",
            arrayOf<Any>("Solo Leveling", "solo leveling", "61", "https://www.facebook.com/a", "https://www.facebook.com/a/posts/2"))
        db.execSQL("INSERT INTO catalog_versions(series,series_key,chapter,source,post) VALUES (?,?,?,?,?)",
            arrayOf<Any>("عمل عربي", "عمل عربي", "1", "https://www.facebook.com/b", "https://www.facebook.com/b/posts/3"))
        if (version >= 6) db.execSQL("UPDATE catalog_versions SET last_page=5 WHERE chapter='60'")
        db.execSQL("INSERT INTO catalog_pages VALUES (1,0,'content://legacy/1')")
        db.execSQL("INSERT INTO catalog_pages VALUES (1,1,'content://legacy/2')")
        db.version = version
        db.close()
        return SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath("reader.db"), null)
    }

    private fun currentColumns(): List<String> {
        val db = SQLiteDatabase.openDatabase(app.getDatabasePath("reader.db").path, null, SQLiteDatabase.OPEN_READONLY)
        return db.rawQuery("PRAGMA table_info(catalog_versions)", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(1)) }.also { db.close() }
        }
    }

    @Test fun everyLegacyVersionUpgradesToTheCurrentSchema() {
        app.deleteDatabase("reader.db")
        Store(app).also { it.writableDatabase; it.close() }
        val fresh = currentColumns()

        for (version in 3..6) {
            legacy(version).close()
            Store(app).also { it.writableDatabase; it.close() }
            assertEquals("v$version must end up shaped like a fresh install", fresh, currentColumns())
        }
    }

    @Test fun legacyChaptersKeepTheirSeriesGrouping() {
        for (version in 3..6) {
            legacy(version).close()
            Store(app).use { store ->
                assertEquals("v$version series count", 2, store.series().size)
                val solo = store.series().first { it.title == "Solo Leveling" }
                assertEquals("v$version chapter count", 2, solo.chapterCount)
                assertEquals("v$version latest chapter", "61", solo.latestChapter)
            }
        }
    }

    @Test fun legacyPagesAndProgressSurvive() {
        legacy(6).close()
        Store(app).use { store ->
            val series = store.series().first { it.title == "Solo Leveling" }
            val chapter = store.seriesDetail(series.id)!!.chapters.first { it.number == "60" }
            assertEquals(2, chapter.pageCount)
            assertEquals(5, chapter.lastPage)
            assertEquals(2, store.pages(chapter.id).size)
        }
    }

    @Test fun noChapterIsLeftOrphaned() {
        for (version in 3..6) {
            legacy(version).close()
            Store(app).use { store ->
                val db = SQLiteDatabase.openDatabase(app.getDatabasePath("reader.db").path, null, SQLiteDatabase.OPEN_READONLY)
                val orphans = db.rawQuery("SELECT count(*) FROM catalog_versions WHERE series_id=0", null).use {
                    it.moveToFirst(); it.getInt(0)
                }
                db.close()
                assertEquals("v$version must repoint every chapter", 0, orphans)
            }
        }
    }

    @Test fun legacyCheckRowsAreReexaminedNotTrusted() {
        legacy(6).close()
        Store(app).use { store ->
            // checked_at defaults to 0, so a row from an old build is past the recheck window.
            assertEquals(emptySet<String>(), store.checkedPosts("https://www.facebook.com/a"))
        }
    }

    @Test fun arabicLegacySeriesKeySurvives() {
        legacy(6).close()
        Store(app).use { store ->
            assertTrue("the Arabic series must keep its own row",
                store.series().any { it.title == "عمل عربي" })
        }
    }
}

private inline fun <T : java.io.Closeable, R> T.use(block: (T) -> R): R =
    try { block(this) } finally { close() }
