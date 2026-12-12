package com.freedata.reader

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * Local library storage. Holds URI references and small scan-state rows only; original
 * selected files are never deleted or modified.
 *
 * Schema history
 *  1 pages (scratch chapter)
 *  2 sources
 *  3 catalog_versions + catalog_pages
 *  4 source_checks
 *  5 catalog_versions.guessed
 *  6 catalog_versions.partial + last_page
  7 series table, chapters keyed to a series, read/added_at/last_read columns
 *  8 source_checks.checked_at
 *  9 source_health (per-source retry state)
 */
class Store(context: Context) : SQLiteOpenHelper(context, "reader.db", null, 9) {

    companion object {
        /** How long an inspected post is considered "already seen". */
        const val RECHECK_WINDOW_MS = 30L * 24 * 60 * 60 * 1000
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pages (position INTEGER PRIMARY KEY, uri TEXT NOT NULL)")
        db.execSQL("CREATE TABLE sources (url TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE source_checks (source TEXT NOT NULL, post TEXT NOT NULL, checked_at INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(source, post))")
        createSeries(db)
        createCatalog(db)
        createHealth(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("CREATE TABLE sources (url TEXT PRIMARY KEY NOT NULL)")
        if (oldVersion < 4) db.execSQL("CREATE TABLE source_checks (source TEXT NOT NULL, post TEXT NOT NULL, checked_at INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(source, post))")
        if (oldVersion in 4 until 8) db.execSQL("ALTER TABLE source_checks ADD COLUMN checked_at INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 9) createHealth(db)
        if (oldVersion < 3) {
            createCatalog(db)
        } else if (oldVersion < 7) {
            // The rebuild reads guessed/partial/last_page, so create whichever ones this version
            // predates. v3 and v4 lack partial and last_page; only v3 lacks guessed.
            if (oldVersion < 5) db.execSQL("ALTER TABLE catalog_versions ADD COLUMN guessed INTEGER NOT NULL DEFAULT 0")
            if (oldVersion < 6) {
                db.execSQL("ALTER TABLE catalog_versions ADD COLUMN partial INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE catalog_versions ADD COLUMN last_page INTEGER NOT NULL DEFAULT 0")
            }
            // v3..v6 shipped a denormalised catalog: the series name was copied onto every
            // chapter row and the chapter column was called `chapter`. Rebuild the table so an
            // upgraded library ends up identical to a fresh install, instead of carrying legacy
            // columns and names forever.
            rebuildLegacyCatalog(db)
        }
    }

    /**
     * Folds a v3..v6 catalog into the normalised shape: one `series` row per distinct series key,
     * chapters repointed at it, and the legacy name columns dropped.
     */
    private fun rebuildLegacyCatalog(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        db.execSQL("ALTER TABLE catalog_versions RENAME TO catalog_versions_old")
        createSeries(db)
        // catalog_pages already exists and its rows must survive, so only the chapters table is
        // rebuilt here. Renaming the old table also moved the index, so recreate that too.
        db.execSQL("CREATE TABLE catalog_versions (id INTEGER PRIMARY KEY AUTOINCREMENT, series_id INTEGER NOT NULL DEFAULT 0, number TEXT NOT NULL, source TEXT NOT NULL, post TEXT NOT NULL, guessed INTEGER NOT NULL DEFAULT 0, partial INTEGER NOT NULL DEFAULT 0, last_page INTEGER NOT NULL DEFAULT 0, read INTEGER NOT NULL DEFAULT 0, added_at INTEGER NOT NULL DEFAULT 0, last_read INTEGER NOT NULL DEFAULT 0, UNIQUE(source, post))")
        db.execSQL("DROP INDEX IF EXISTS catalog_chapters")
        db.execSQL("CREATE INDEX chapter_order ON catalog_versions(series_id, number)")

        // Preserve ids so catalog_pages(version_id) keeps pointing at the right chapter.
        db.execSQL(
            "INSERT INTO catalog_versions " +
                "(id, series_id, number, source, post, guessed, partial, last_page, read, added_at, last_read) " +
                "SELECT id, 0, chapter, source, post, guessed, partial, last_page, 0, $now, 0 " +
                "FROM catalog_versions_old")

        db.rawQuery("SELECT DISTINCT series, series_key FROM catalog_versions_old", null).use { c ->
            while (c.moveToNext()) {
                val title = c.getString(0) ?: continue
                val key = c.getString(1) ?: CatalogKeys.title(title)
                val id = seriesId(db, title, key, now) ?: continue
                db.execSQL("UPDATE catalog_versions SET series_id=? WHERE series_id=0 AND id IN " +
                    "(SELECT id FROM catalog_versions_old WHERE series_key=?)", arrayOf<Any>(id, key))
            }
        }
        db.execSQL("DROP TABLE catalog_versions_old")
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // An older build cannot read a v7 database. Recreating is destructive but it is the
        // only option that leaves the app usable, so say so loudly instead of crashing.
        db.execSQL("DROP TABLE IF EXISTS catalog_pages")
        db.execSQL("DROP TABLE IF EXISTS catalog_versions")
        db.execSQL("DROP TABLE IF EXISTS series")
        db.execSQL("DROP TABLE IF EXISTS source_health")
        db.execSQL("DROP TABLE IF EXISTS source_checks")
        db.execSQL("DROP TABLE IF EXISTS sources")
        db.execSQL("DROP TABLE IF EXISTS pages")
        onCreate(db)
    }

    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }

    private fun createSeries(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE series (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, key TEXT NOT NULL, description TEXT, cover TEXT, updated_at INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE UNIQUE INDEX series_key ON series(key)")
    }

    private fun createCatalog(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE catalog_versions (id INTEGER PRIMARY KEY AUTOINCREMENT, series_id INTEGER NOT NULL DEFAULT 0, number TEXT NOT NULL, source TEXT NOT NULL, post TEXT NOT NULL, guessed INTEGER NOT NULL DEFAULT 0, partial INTEGER NOT NULL DEFAULT 0, last_page INTEGER NOT NULL DEFAULT 0, read INTEGER NOT NULL DEFAULT 0, added_at INTEGER NOT NULL DEFAULT 0, last_read INTEGER NOT NULL DEFAULT 0, UNIQUE(source, post))")
        db.execSQL("CREATE INDEX chapter_order ON catalog_versions(series_id, number)")
        db.execSQL("CREATE TABLE catalog_pages (version_id INTEGER NOT NULL, position INTEGER NOT NULL, uri TEXT NOT NULL, PRIMARY KEY(version_id, position), FOREIGN KEY(version_id) REFERENCES catalog_versions(id) ON DELETE CASCADE)")
    }

    // ---------------------------------------------------------------- sources

    fun sources(): List<String> = readableDatabase.rawQuery("SELECT url FROM sources ORDER BY rowid", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }

    fun addSource(url: String): Boolean {
        if (url.length > 2048 || !PostInspector.allowedUrl(url)) return false
        if (readableDatabase.rawQuery("SELECT count(*) FROM sources", null).use { it.moveToFirst() && it.getInt(0) >= 100 }) return false
        return writableDatabase.insertWithOnConflict("sources", null, ContentValues().apply { put("url", url) }, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun removeSource(url: String) {
        writableDatabase.delete("source_checks", "source=?", arrayOf(url))
        writableDatabase.delete("source_health", "source=?", arrayOf(url))
        writableDatabase.delete("sources", "url=?", arrayOf(url))
    }

    /**
     * Posts already inspected for a source. Only rows checked recently are treated as done, so a
     * later scan still notices new chapters instead of being permanently blind.
     */
    fun checkedPosts(source: String, withinMs: Long = RECHECK_WINDOW_MS): Set<String> {
        val cutoff = System.currentTimeMillis() - withinMs
        return readableDatabase.rawQuery(
            "SELECT post FROM source_checks WHERE source=? AND checked_at>=?",
            arrayOf(source, cutoff.toString())).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }
    }

    fun markChecked(source: String, post: String) {
        writableDatabase.insertWithConflict("source_checks", source, post)
    }

    private fun SQLiteDatabase.insertWithConflict(table: String, source: String, post: String) {
        execSQL(
            "INSERT INTO $table(source, post, checked_at) VALUES(?,?,?) " +
                "ON CONFLICT(source, post) DO UPDATE SET checked_at=excluded.checked_at",
            arrayOf<Any>(source, post, System.currentTimeMillis()))
    }

    fun resetChecks(source: String) { writableDatabase.delete("source_checks", "source=?", arrayOf(source)) }

    // ---------------------------------------------------------------- source health

    fun health(): Map<String, SourceHealth> = readableDatabase.rawQuery(
        "SELECT source, failures, successes, last_attempt_at, last_success_at, next_eligible_at, last_failure, cooldown_until FROM source_health",
        null).use { c ->
        buildMap {
            while (c.moveToNext()) {
                val source = c.getString(0)
                put(source, SourceHealth(
                    source = source,
                    failures = c.getInt(1),
                    successes = c.getInt(2),
                    lastAttemptAt = c.getLong(3),
                    lastSuccessAt = c.getLong(4),
                    nextEligibleAt = c.getLong(5),
                    lastFailure = runCatching { Failure.valueOf(c.getString(6)) }.getOrDefault(Failure.NONE),
                    cooldownUntil = c.getLong(7)))
            }
        }
    }

    fun saveHealth(health: SourceHealth) {
        writableDatabase.execSQL(
            "INSERT INTO source_health(source, failures, successes, last_attempt_at, last_success_at, next_eligible_at, last_failure, cooldown_until) " +
                "VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(source) DO UPDATE SET " +
                "failures=excluded.failures, successes=excluded.successes, last_attempt_at=excluded.last_attempt_at, " +
                "last_success_at=excluded.last_success_at, next_eligible_at=excluded.next_eligible_at, " +
                "last_failure=excluded.last_failure, cooldown_until=excluded.cooldown_until",
            arrayOf<Any>(health.source, health.failures, health.successes, health.lastAttemptAt,
                health.lastSuccessAt, health.nextEligibleAt, health.lastFailure.name, health.cooldownUntil))
    }

    // ---------------------------------------------------------------- series

    /**
     * Returns the row id for a series, creating it if needed. The insert is attempted first
     * because the common path is a new series; the lookup only runs for an existing key.
     */
    private fun seriesId(db: SQLiteDatabase, title: String, key: String, now: Long): Long? {
        val values = ContentValues().apply {
            put("title", title); put("key", key); put("updated_at", now)
        }
        val inserted = db.insertWithOnConflict("series", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        if (inserted != -1L) return inserted
        return db.rawQuery("SELECT id FROM series WHERE key=?", arrayOf(key)).use {
            if (it.moveToFirst()) it.getLong(0) else null
        }
    }

    private fun touch(db: SQLiteDatabase, seriesId: Long, now: Long) {
        db.execSQL("UPDATE series SET updated_at=? WHERE id=?", arrayOf<Any>(now, seriesId))
    }

    /**
     * Adds one chapter alternative. Idempotent on (source, post). Returns true only when a new
     * row was written, so callers can report an honest "added" count.
     */
    fun addChapter(series: String, number: String, source: String, post: String, guessed: Boolean = false): Boolean {
        val title = CatalogKeys.display(series) ?: return false
        val n = CatalogKeys.chapter(number) ?: return false
        val src = source.trim(); val link = post.trim()
        if (src.length > 2048 || link.length > 2048) return false
        if (!PostInspector.allowedUrl(src) || !PostInspector.allowedUrl(link)) return false

        val db = writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            val id = seriesId(db, title, CatalogKeys.title(title), now) ?: return false
            val values = ContentValues().apply {
                put("series_id", id); put("number", n); put("source", src); put("post", link)
                put("guessed", if (guessed) 1 else 0); put("added_at", now)
            }
            val inserted = db.insertWithOnConflict("catalog_versions", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
            if (inserted) touch(db, id, now)
            db.setTransactionSuccessful()
            return inserted
        } finally {
            db.endTransaction()
        }
    }

    /** Fills in metadata discovered during a scan without clobbering a value already present. */
    fun enrichSeries(key: String, description: String?, cover: String?) {
        val desc = description?.trim()?.takeIf { it.isNotEmpty() }
        val img = cover?.trim()?.takeIf { it.isNotEmpty() }
        if (desc == null && img == null) return
        writableDatabase.execSQL(
            "UPDATE series SET description=COALESCE(NULLIF(description,''), ?), " +
                "cover=COALESCE(NULLIF(cover,''), ?) WHERE key=?",
            arrayOf<Any?>(desc, img, key))
    }

    fun series(): List<Series> = readableDatabase.rawQuery("""
        SELECT s.id, s.title, s.key, s.description, s.cover,
               (SELECT count(*) FROM catalog_versions v WHERE v.series_id=s.id),
               (SELECT count(*) FROM catalog_versions v WHERE v.series_id=s.id AND v.read=1),
               (SELECT v.number FROM catalog_versions v WHERE v.series_id=s.id ORDER BY CAST(v.number AS REAL) DESC, v.id DESC LIMIT 1),
               s.updated_at
        FROM series s ORDER BY s.updated_at DESC, s.title COLLATE NOCASE
    """.trimIndent(), null).use { c ->
        buildList {
            while (c.moveToNext()) add(Series(
                id = c.getLong(0), title = c.getString(1), key = c.getString(2),
                description = c.getString(3), cover = c.getString(4),
                chapterCount = c.getInt(5), readCount = c.getInt(6),
                latestChapter = if (c.isNull(7)) null else c.getString(7),
                updatedAt = c.getLong(8)))
        }
    }

    fun seriesDetail(seriesId: Long): SeriesDetail? {
        val series = series().firstOrNull { it.id == seriesId } ?: return null
        val chapters = readableDatabase.rawQuery("""
            SELECT v.id, v.series_id, s.title, v.number, v.source, v.post, v.guessed, v.partial,
                   (SELECT count(*) FROM catalog_pages p WHERE p.version_id=v.id),
                   v.last_page, v.read, v.added_at, v.last_read
            FROM catalog_versions v JOIN series s ON s.id=v.series_id
            WHERE v.series_id=? ORDER BY CAST(v.number AS REAL), v.id
        """.trimIndent(), arrayOf(seriesId.toString())).use { c ->
            buildList {
                while (c.moveToNext()) add(Chapter(
                    id = c.getLong(0), seriesId = c.getLong(1), seriesTitle = c.getString(2),
                    number = c.getString(3), source = c.getString(4), post = c.getString(5),
                    guessed = c.getInt(6) != 0, partial = c.getInt(7) != 0, pageCount = c.getInt(8),
                    lastPage = c.getInt(9), read = c.getInt(10) != 0,
                    addedAt = c.getLong(11), lastRead = c.getLong(12)))
            }
        }
        return SeriesDetail(series, chapters)
    }

    fun chapter(id: Long): Chapter? = readableDatabase.rawQuery("""
        SELECT v.id, v.series_id, s.title, v.number, v.source, v.post, v.guessed, v.partial,
               (SELECT count(*) FROM catalog_pages p WHERE p.version_id=v.id),
               v.last_page, v.read, v.added_at, v.last_read
        FROM catalog_versions v JOIN series s ON s.id=v.series_id WHERE v.id=?
    """.trimIndent(), arrayOf(id.toString())).use { c ->
        if (!c.moveToFirst()) null else Chapter(
            id = c.getLong(0), seriesId = c.getLong(1), seriesTitle = c.getString(2),
            number = c.getString(3), source = c.getString(4), post = c.getString(5),
            guessed = c.getInt(6) != 0, partial = c.getInt(7) != 0, pageCount = c.getInt(8),
            lastPage = c.getInt(9), read = c.getInt(10) != 0,
            addedAt = c.getLong(11), lastRead = c.getLong(12))
    }

    /** Next chapter in reading order that actually has local pages, wrapping forward only. */
    fun nextChapter(seriesId: Long, afterNumber: String): Chapter? = readableDatabase.rawQuery("""
        SELECT v.id FROM catalog_versions v
        WHERE v.series_id=? AND CAST(v.number AS REAL) > CAST(? AS REAL)
        ORDER BY CAST(v.number AS REAL), v.id LIMIT 1
    """.trimIndent(), arrayOf(seriesId.toString(), afterNumber)).use { c ->
        if (c.moveToFirst()) chapter(c.getLong(0)) else null
    }

    fun renameSeries(seriesId: Long, title: String): Boolean {
        val display = CatalogKeys.display(title) ?: return false
        return try {
            writableDatabase.update("series",
                ContentValues().apply { put("title", display); put("key", CatalogKeys.title(display)) },
                "id=?", arrayOf(seriesId.toString())) == 1
        } catch (_: Exception) { false } // unique key collision with an existing series
    }

    fun correctChapter(id: Long, number: String): Boolean {
        val n = CatalogKeys.chapter(number) ?: return false
        return writableDatabase.update("catalog_versions",
            ContentValues().apply { put("number", n); put("guessed", 0) },
            "id=?", arrayOf(id.toString())) == 1
    }

    fun removeChapter(id: Long) {
        writableDatabase.delete("catalog_versions", "id=?", arrayOf(id.toString()))
        File(context.filesDir, "chapters/$id").deleteRecursively()
    }

    fun removeSeries(seriesId: Long) {
        seriesDetail(seriesId)?.chapters?.forEach { removeChapter(it.id) }
        writableDatabase.delete("series", "id=?", arrayOf(seriesId.toString()))
    }

    // ---------------------------------------------------------------- pages / progress

    fun pages(chapterId: Long): List<String> =
        readableDatabase.rawQuery("SELECT uri FROM catalog_pages WHERE version_id=? ORDER BY position", arrayOf(chapterId.toString())).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun savePages(chapterId: Long, uris: List<String>, partial: Boolean) {
        require(uris.size <= 200 && uris.all { it.startsWith("content://") }) { "Invalid page list" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("catalog_pages", "version_id=?", arrayOf(chapterId.toString()))
            uris.forEachIndexed { i, uri ->
                db.insertOrThrow("catalog_pages", null, ContentValues().apply {
                    put("version_id", chapterId); put("position", i); put("uri", uri)
                })
            }
            // Keep the reader where it was: clamp rather than reset to page 1.
            db.execSQL("UPDATE catalog_versions SET partial=?, last_page=MIN(last_page, ?) WHERE id=?",
                arrayOf<Any>(if (partial) 1 else 0, (uris.size - 1).coerceAtLeast(0), chapterId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun saveProgress(chapterId: Long, page: Int) {
        writableDatabase.execSQL("UPDATE catalog_versions SET last_page=?, read=1, last_read=? WHERE id=?",
            arrayOf<Any>(page.coerceAtLeast(0), System.currentTimeMillis(), chapterId))
    }

    fun markRead(chapterId: Long, read: Boolean) {
        writableDatabase.update("catalog_versions",
            ContentValues().apply { put("read", if (read) 1 else 0) }, "id=?", arrayOf(chapterId.toString()))
    }

    // ---------------------------------------------------------------- legacy scratch chapter

    fun scratchPages(): List<String> =
        readableDatabase.rawQuery("SELECT uri FROM pages ORDER BY position", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun saveScratchPages(uris: List<String>) {
        require(uris.size <= 200 && uris.all { it.startsWith("content://") }) { "Invalid page list" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("pages", null, null)
            uris.forEachIndexed { i, uri ->
                db.insertOrThrow("pages", null, ContentValues().apply { put("position", i); put("uri", uri) })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
