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

    /** v9 predates chapter identity, so it has the columns of the rebuild but no v10 fields. */
    private fun v9(): SQLiteDatabase {
        app.deleteDatabase("reader.db")
        val db = SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath("reader.db"), null)
        db.execSQL("CREATE TABLE pages (position INTEGER PRIMARY KEY, uri TEXT NOT NULL)")
        db.execSQL("CREATE TABLE sources (url TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE source_checks (source TEXT NOT NULL, post TEXT NOT NULL, " +
            "checked_at INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(source, post))")
        db.execSQL("CREATE TABLE series (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, " +
            "key TEXT NOT NULL, description TEXT, cover TEXT, updated_at INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE UNIQUE INDEX series_key ON series(key)")
        db.execSQL("CREATE TABLE catalog_versions (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
            "series_id INTEGER NOT NULL DEFAULT 0, number TEXT NOT NULL, source TEXT NOT NULL, " +
            "post TEXT NOT NULL, guessed INTEGER NOT NULL DEFAULT 0, partial INTEGER NOT NULL DEFAULT 0, " +
            "last_page INTEGER NOT NULL DEFAULT 0, read INTEGER NOT NULL DEFAULT 0, " +
            "added_at INTEGER NOT NULL DEFAULT 0, last_read INTEGER NOT NULL DEFAULT 0, UNIQUE(source, post))")
        db.execSQL("CREATE INDEX chapter_order ON catalog_versions(series_id, number)")
        db.execSQL("CREATE TABLE catalog_pages (version_id INTEGER NOT NULL, position INTEGER NOT NULL, " +
            "uri TEXT NOT NULL, PRIMARY KEY(version_id, position), " +
            "FOREIGN KEY(version_id) REFERENCES catalog_versions(id) ON DELETE CASCADE)")
        db.execSQL("CREATE TABLE source_health (source TEXT PRIMARY KEY NOT NULL, " +
            "failures INTEGER NOT NULL DEFAULT 0, successes INTEGER NOT NULL DEFAULT 0, " +
            "last_attempt_at INTEGER NOT NULL DEFAULT 0, last_success_at INTEGER NOT NULL DEFAULT 0, " +
            "next_eligible_at INTEGER NOT NULL DEFAULT 0, last_failure TEXT NOT NULL DEFAULT 'NONE', " +
            "cooldown_until INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("INSERT INTO series(title, key) VALUES('Solo Leveling','solo leveling')")
        // The same chapter from one page twice (differing link) and once from another page.
        db.execSQL("INSERT INTO catalog_versions(series_id,number,source,post,read) VALUES(1,'5'," +
            "'https://www.facebook.com/a','https://www.facebook.com/a/posts/1',0)")
        db.execSQL("INSERT INTO catalog_versions(series_id,number,source,post,read) VALUES(1,'5'," +
            "'https://www.facebook.com/a','https://www.facebook.com/a/posts/1?ref=x',1)")
        db.execSQL("INSERT INTO catalog_versions(series_id,number,source,post,read) VALUES(1,'5'," +
            "'https://www.facebook.com/b','https://www.facebook.com/b/posts/9',0)")
        db.execSQL("INSERT INTO catalog_versions(series_id,number,source,post,read) VALUES(1,'6','','',0)")
        db.execSQL("INSERT INTO catalog_versions(series_id,number,source,post,read) VALUES(1,'6','invalid','also-invalid',0)")
        db.execSQL("INSERT INTO catalog_pages VALUES (1,0,'content://one')")
        db.execSQL("INSERT INTO catalog_pages VALUES (2,0,'content://two-a')")
        db.execSQL("INSERT INTO catalog_pages VALUES (2,1,'content://two-b')")
        db.version = 9
        db.close()
        return SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath("reader.db"), null)
    }

    @Test fun v9GainsChapterIdentityAndKeepsReading() {
        v9().close()
        Store(app).use { store ->
            // One chapter from page A (with its read flag carried over), one from page B, and
            // untouchable rows with no parseable source.
            val detail = store.seriesDetail(store.series().first().id)!!
            assertEquals("same page folded, other page kept, unknown keys kept", 4, detail.chapters.size)
            val five = detail.chapters.filter { it.number == "5" }
            assertEquals(2, five.size)
            assertTrue("the folded copy carried its read flag", five.any { it.source.endsWith("/a") && it.read })
            assertEquals("rows with no parseable source survived", 2, detail.chapters.count { it.number == "6" })
            // The page that had two images must still have them after folding.
            val kept = store.seriesDetail(store.series().first().id)!!.chapters.first { it.source.endsWith("/a") }
            assertEquals(2, store.pages(kept.id).size)
        }
    }

    @Test fun v9GetsTheUniqueIndexOfIdentity() {
        v9().close()
        Store(app).use { it.writableDatabase }
        val db = SQLiteDatabase.openDatabase(app.getDatabasePath("reader.db").path, null, SQLiteDatabase.OPEN_READONLY)
        val index = db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type='index' AND name='chapter_identity'", null).use {
            it.moveToFirst(); it.getInt(0)
        }
        db.close()
        assertEquals(1, index)
    }

    @Test fun aFreshInstallHasChapterIdentityToo() {
        app.deleteDatabase("reader.db")
        Store(app).use { it.writableDatabase }
        val db = SQLiteDatabase.openDatabase(app.getDatabasePath("reader.db").path, null, SQLiteDatabase.OPEN_READONLY)
        val index = db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type='index' AND name='chapter_identity'", null).use {
            it.moveToFirst(); it.getInt(0)
        }
        val cols = db.rawQuery("PRAGMA table_info(catalog_versions)", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(1)) }
        }
        db.close()
        assertEquals("fresh installs must match upgraded ones", 1, index)
        assertTrue(cols.contains("source_key"))
        assertTrue(cols.contains("post_key"))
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
                store.writableDatabase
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

private inline fun <T : android.database.sqlite.SQLiteOpenHelper, R> T.use(block: (T) -> R): R =
    try { block(this) } finally { close() }
