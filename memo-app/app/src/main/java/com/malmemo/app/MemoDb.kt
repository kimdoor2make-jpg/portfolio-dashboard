package com.malmemo.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.malmemo.core.Category

/**
 * 메모 한 건. 모든 기록은 이 한 테이블에만 쌓인다.
 * eventAt 이 있으면 일정이기도 하다. allDay 이면 eventAt 은 그 날 0시.
 */
data class Memo(
    val id: Long = 0,
    val text: String,
    val createdAt: Long,
    val category: Category,
    val eventAt: Long? = null,
    val allDay: Boolean = false,
    val alarmOn: Boolean = true,
)

class MemoDb private constructor(context: Context) :
    SQLiteOpenHelper(context, "memos.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE memos (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                text TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                category TEXT NOT NULL,
                event_at INTEGER,
                all_day INTEGER NOT NULL DEFAULT 0,
                alarm_on INTEGER NOT NULL DEFAULT 1
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun all(): List<Memo> = query(null, null)

    fun get(id: Long): Memo? = query("id = ?", arrayOf(id.toString())).firstOrNull()

    fun insert(memo: Memo): Long = writableDatabase.insert("memos", null, values(memo))

    fun update(memo: Memo) {
        writableDatabase.update("memos", values(memo), "id = ?", arrayOf(memo.id.toString()))
    }

    fun delete(id: Long) {
        writableDatabase.delete("memos", "id = ?", arrayOf(id.toString()))
    }

    private fun query(where: String?, args: Array<String>?): List<Memo> {
        val list = ArrayList<Memo>()
        readableDatabase.query("memos", null, where, args, null, null, "created_at DESC, id DESC").use { c ->
            while (c.moveToNext()) list.add(read(c))
        }
        return list
    }

    private fun read(c: Cursor): Memo {
        val eventIdx = c.getColumnIndexOrThrow("event_at")
        return Memo(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            text = c.getString(c.getColumnIndexOrThrow("text")),
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            category = Category.fromName(c.getString(c.getColumnIndexOrThrow("category"))),
            eventAt = if (c.isNull(eventIdx)) null else c.getLong(eventIdx),
            allDay = c.getInt(c.getColumnIndexOrThrow("all_day")) != 0,
            alarmOn = c.getInt(c.getColumnIndexOrThrow("alarm_on")) != 0,
        )
    }

    private fun values(memo: Memo) = ContentValues().apply {
        put("text", memo.text)
        put("created_at", memo.createdAt)
        put("category", memo.category.name)
        if (memo.eventAt == null) putNull("event_at") else put("event_at", memo.eventAt)
        put("all_day", if (memo.allDay) 1 else 0)
        put("alarm_on", if (memo.alarmOn) 1 else 0)
    }

    companion object {
        @Volatile
        private var instance: MemoDb? = null

        fun get(context: Context): MemoDb = instance ?: synchronized(this) {
            instance ?: MemoDb(context.applicationContext).also { instance = it }
        }
    }
}
