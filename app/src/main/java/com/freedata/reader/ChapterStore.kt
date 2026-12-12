package com.freedata.reader

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Stores URI references only. Original selected files are never deleted or modified. */
class ChapterStore(context: Context) : SQLiteOpenHelper(context, "reader.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pages (position INTEGER PRIMARY KEY, uri TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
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
