package com.freedata.reader

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Stores URI references only. Original selected files are never deleted or modified. */
class ChapterStore(context: Context) : SQLiteOpenHelper(context, "reader.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pages (position INTEGER PRIMARY KEY, uri TEXT NOT NULL)")
        db.execSQL("CREATE TABLE sources (url TEXT PRIMARY KEY NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("CREATE TABLE sources (url TEXT PRIMARY KEY NOT NULL)")
    }
    fun loadSources(): List<String> = readableDatabase.rawQuery("SELECT url FROM sources ORDER BY rowid", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }
    fun addSource(url: String) {
        require(url.length <= 2048 && PostInspector.allowedUrl(url) && loadSources().size < 100)
        writableDatabase.insertWithOnConflict("sources", null, ContentValues().apply { put("url", url) }, SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun removeSource(url: String) { writableDatabase.delete("sources", "url = ?", arrayOf(url)) }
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
