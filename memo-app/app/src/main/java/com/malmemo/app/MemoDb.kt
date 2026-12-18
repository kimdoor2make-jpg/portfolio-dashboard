package com.malmemo.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.malmemo.core.Category
import com.malmemo.core.Repeat
import java.util.UUID

/**
 * 메모 한 건. 모든 기록은 이 한 테이블에만 쌓인다.
 * eventAt 이 있으면 일정이기도 하다. allDay 이면 eventAt 은 그 날 0시.
 * 반복 일정이면 eventAt 은 첫 회차이고, 이후 회차는 repeat 주기로 계산한다.
 * calendarEventId 는 휴대폰 캘린더에 넣은 일정의 ID.
 *
 * uid·updatedAt·deleted 는 컴퓨터와 연동할 때 쓴다: uid 는 기기가 달라도 같은 기록임을 알아보는 이름,
 * updatedAt 은 마지막으로 고친 시각(더 나중 것이 이긴다), deleted 는 "지웠다"는 표시.
 * 지운 기록은 내용만 비우고 표시를 남겨, 연동된 다른 기기에서도 지워지게 한다.
 */
data class Memo(
    val id: Long = 0,
    val text: String,
    val createdAt: Long,
    val category: Category,
    val eventAt: Long? = null,
    val allDay: Boolean = false,
    val alarmOn: Boolean = true,
    val repeat: Repeat = Repeat.NONE,
    val calendarEventId: Long? = null,
    val uid: String = "",
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
)

class MemoDb private constructor(context: Context) :
    SQLiteOpenHelper(context, "memos.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE memos (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                text TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                category TEXT NOT NULL,
                event_at INTEGER,
                all_day INTEGER NOT NULL DEFAULT 0,
                alarm_on INTEGER NOT NULL DEFAULT 1,
                repeat TEXT NOT NULL DEFAULT 'NONE',
                calendar_event_id INTEGER,
                uid TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE memos ADD COLUMN repeat TEXT NOT NULL DEFAULT 'NONE'")
            db.execSQL("ALTER TABLE memos ADD COLUMN calendar_event_id INTEGER")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE memos ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE memos ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE memos ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE memos SET updated_at = created_at")
            // 이미 있던 기록마다 고유한 이름을 붙인다.
            val ids = ArrayList<Long>()
            db.rawQuery("SELECT id FROM memos", null).use { c -> while (c.moveToNext()) ids.add(c.getLong(0)) }
            for (id in ids) {
                db.execSQL("UPDATE memos SET uid = ? WHERE id = ?", arrayOf<Any>(UUID.randomUUID().toString(), id))
            }
        }
    }

    /** 화면에 보이는 기록(지운 것 제외), 최신순. */
    fun all(): List<Memo> = query("deleted = 0", null)

    /** 지운 표시까지 포함한 전부. 연동할 때 쓴다. */
    fun allWithDeleted(): List<Memo> = query(null, null)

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
        val calendarIdx = c.getColumnIndexOrThrow("calendar_event_id")
        return Memo(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            text = c.getString(c.getColumnIndexOrThrow("text")),
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            category = Category.fromName(c.getString(c.getColumnIndexOrThrow("category"))),
            eventAt = if (c.isNull(eventIdx)) null else c.getLong(eventIdx),
            allDay = c.getInt(c.getColumnIndexOrThrow("all_day")) != 0,
            alarmOn = c.getInt(c.getColumnIndexOrThrow("alarm_on")) != 0,
            repeat = Repeat.fromName(c.getString(c.getColumnIndexOrThrow("repeat"))),
            calendarEventId = if (c.isNull(calendarIdx)) null else c.getLong(calendarIdx),
            uid = c.getString(c.getColumnIndexOrThrow("uid")),
            updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
            deleted = c.getInt(c.getColumnIndexOrThrow("deleted")) != 0,
        )
    }

    private fun values(memo: Memo) = ContentValues().apply {
        put("text", memo.text)
        put("created_at", memo.createdAt)
        put("category", memo.category.name)
        if (memo.eventAt == null) putNull("event_at") else put("event_at", memo.eventAt)
        put("all_day", if (memo.allDay) 1 else 0)
        put("alarm_on", if (memo.alarmOn) 1 else 0)
        put("repeat", memo.repeat.name)
        if (memo.calendarEventId == null) putNull("calendar_event_id") else put("calendar_event_id", memo.calendarEventId)
        put("uid", memo.uid)
        put("updated_at", memo.updatedAt)
        put("deleted", if (memo.deleted) 1 else 0)
    }

    companion object {
        @Volatile
        private var instance: MemoDb? = null

        fun get(context: Context): MemoDb = instance ?: synchronized(this) {
            instance ?: MemoDb(context.applicationContext).also { instance = it }
        }

        /** 테스트 사이에 DB 를 새로 열기 위한 것. */
        internal fun closeForTest() = synchronized(this) {
            instance?.close()
            instance = null
        }
    }
}
