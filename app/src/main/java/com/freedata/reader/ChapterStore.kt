package com.freedata.reader

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Stores URI references only. Original selected files are never deleted or modified. */
class ChapterStore(private val context: Context) : SQLiteOpenHelper(context, "reader.db", null, 6) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pages (position INTEGER PRIMARY KEY, uri TEXT NOT NULL)")
        db.execSQL("CREATE TABLE sources (url TEXT PRIMARY KEY NOT NULL)")
        createCatalog(db)
        createScanState(db)
        db.execSQL("ALTER TABLE catalog_versions ADD COLUMN guessed INTEGER NOT NULL DEFAULT 0")
        addReadingState(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("CREATE TABLE sources (url TEXT PRIMARY KEY NOT NULL)")
        if (oldVersion < 3) createCatalog(db)
        if (oldVersion < 4) createScanState(db)
        if (oldVersion < 5) db.execSQL("ALTER TABLE catalog_versions ADD COLUMN guessed INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 6) addReadingState(db)
    }
    private fun addReadingState(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE catalog_versions ADD COLUMN partial INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE catalog_versions ADD COLUMN last_page INTEGER NOT NULL DEFAULT 0")
    }
    fun lastPage(id: Long): Int = readableDatabase.rawQuery("SELECT last_page FROM catalog_versions WHERE id=?", arrayOf(id.toString())).use { c ->
        if (c.moveToFirst()) c.getInt(0).coerceAtLeast(0) else 0
    }
    fun setLastPage(id: Long, page: Int) {
        writableDatabase.update("catalog_versions", ContentValues().apply { put("last_page", page.coerceAtLeast(0)) }, "id=?", arrayOf(id.toString()))
    }
    private fun createCatalog(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE catalog_versions (id INTEGER PRIMARY KEY AUTOINCREMENT, series TEXT NOT NULL, series_key TEXT NOT NULL, chapter TEXT NOT NULL, source TEXT NOT NULL, post TEXT NOT NULL, UNIQUE(source, post))")
        db.execSQL("CREATE INDEX catalog_chapters ON catalog_versions(series_key, chapter)")
        db.execSQL("CREATE TABLE catalog_pages (version_id INTEGER NOT NULL, position INTEGER NOT NULL, uri TEXT NOT NULL, PRIMARY KEY(version_id, position), FOREIGN KEY(version_id) REFERENCES catalog_versions(id) ON DELETE CASCADE)")
    }
    private fun createScanState(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE source_checks (source TEXT NOT NULL, post TEXT NOT NULL, PRIMARY KEY(source, post))")
    }
    fun checkedPosts(source: String): Set<String> = readableDatabase.rawQuery("SELECT post FROM source_checks WHERE source=?", arrayOf(source)).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }
    fun markChecked(source: String, post: String) {
        writableDatabase.insertWithOnConflict("source_checks", null, ContentValues().apply { put("source", source); put("post", post) }, SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun resetChecks(source: String) { writableDatabase.delete("source_checks", "source=?", arrayOf(source)) }
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    fun addVersion(series: String, chapter: String, source: String, post: String, guessed: Boolean = false): Boolean {
        val display = series.trim().replace(Regex("\\s+"), " ")
        val number = CatalogKeys.chapter(chapter) ?: return false
        if (display.isEmpty() || display.length > 120 || source.length > 2048 || post.length > 2048 ||
            !PostInspector.allowedUrl(source) || !PostInspector.allowedUrl(post)) return false
        val values = ContentValues().apply {
            put("series", display); put("series_key", CatalogKeys.title(display)); put("chapter", number)
            put("source", source.trim()); put("post", post.trim()); put("guessed", if (guessed) 1 else 0)
        }
        return writableDatabase.insertWithOnConflict("catalog_versions", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }
    fun versions(): List<CatalogVersion> = readableDatabase.rawQuery("""
        SELECT v.id, v.series, v.series_key, v.chapter, v.source, v.post, COUNT(p.position), v.guessed, v.partial
        FROM catalog_versions v LEFT JOIN catalog_pages p ON p.version_id=v.id GROUP BY v.id
        ORDER BY v.series_key COLLATE NOCASE, CAST(v.chapter AS REAL), v.id
    """.trimIndent(), null).use { c -> buildList {
        while (c.moveToNext()) add(CatalogVersion(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getInt(6),c.getInt(7) != 0,c.getInt(8) != 0))
    } }
    fun correctVersion(id: Long, series: String, chapter: String): Boolean {
        val display = series.trim().replace(Regex("\\s+"), " ")
        val number = CatalogKeys.chapter(chapter) ?: return false
        if (display.isEmpty() || display.length > 120) return false
        return writableDatabase.update("catalog_versions", ContentValues().apply {
            put("series", display); put("series_key", CatalogKeys.title(display)); put("chapter", number); put("guessed", 0)
        }, "id=?", arrayOf(id.toString())) == 1
    }
    fun removeVersion(id: Long) {
        writableDatabase.delete("catalog_versions", "id=?", arrayOf(id.toString()))
        java.io.File(context.filesDir, "chapters/$id").deleteRecursively()
    }
    fun loadPages(id: Long): List<String> = readableDatabase.rawQuery("SELECT uri FROM catalog_pages WHERE version_id=? ORDER BY position", arrayOf(id.toString())).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }
    fun savePages(id: Long, uris: List<String>, partial: Boolean = false) {
        require(uris.size <= 200 && uris.all { it.startsWith("content://") })
        val db = writableDatabase; db.beginTransaction()
        try {
            db.delete("catalog_pages", "version_id=?", arrayOf(id.toString()))
            uris.forEachIndexed { i, uri -> db.insertOrThrow("catalog_pages", null, ContentValues().apply { put("version_id", id); put("position", i); put("uri", uri) }) }
            val changed = db.update("catalog_versions", ContentValues().apply { put("partial", if (partial) 1 else 0); put("last_page", 0) }, "id=?", arrayOf(id.toString()))
            check(changed == 1) { "Chapter no longer exists" }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun loadSources(): List<String> = readableDatabase.rawQuery("SELECT url FROM sources ORDER BY rowid", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }
    fun addSource(url: String) {
        require(url.length <= 2048 && PostInspector.allowedUrl(url) && loadSources().size < 100)
        writableDatabase.insertWithOnConflict("sources", null, ContentValues().apply { put("url", url) }, SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun removeSource(url: String) { resetChecks(url); writableDatabase.delete("sources", "url = ?", arrayOf(url)) }
    fun load(): List<String> = readableDatabase.rawQuery("SELECT uri FROM pages ORDER BY position", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }
    fun save(uris: List<String>) {
        require(uris.size <= 200 && uris.all { it.startsWith("content://") })
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("pages", null, null)
            uris.forEachIndexed { index, uri ->
                db.insertOrThrow("pages", null, ContentValues().apply { put("position", index); put("uri", uri) })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
