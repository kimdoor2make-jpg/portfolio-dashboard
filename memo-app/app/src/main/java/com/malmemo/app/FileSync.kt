package com.malmemo.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.malmemo.core.Category
import com.malmemo.core.Repeat
import org.json.JSONArray
import org.json.JSONObject

/**
 * 컴퓨터용 말메모와 기록을 맞춘다.
 *
 * 두 기기가 같은 "연동 파일" 하나를 읽고 쓴다. 이 앱은 인터넷을 쓰지 않고 사용자가 고른 파일에만 쓰며,
 * 그 파일을 다른 기기로 나르는 일은 파일이 놓인 곳(예: 구글 드라이브)이 맡는다.
 *
 * 합치는 규칙: 같은 기록(uid)은 더 나중에 고친 쪽(updatedAt)이 이긴다. 지운 기록은 지움 표시로 전달된다.
 */
object FileSync {
    /** 연동 파일을 읽고 쓰는 방법. 테스트에서는 가짜로 바꿔 끼운다. */
    interface Io {
        fun read(): String
        fun write(text: String)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun uri(context: Context): Uri? = prefs(context).getString("sync_uri", null)?.let(Uri::parse)

    fun isEnabled(context: Context): Boolean = uri(context) != null

    fun fileName(context: Context): String? =
        if (isEnabled(context)) prefs(context).getString("sync_name", "연동 파일") else null

    fun enable(context: Context, uri: Uri) {
        // 앱을 껐다 켜도 이 파일을 계속 읽고 쓸 수 있게 허락을 붙잡아 둔다.
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        prefs(context).edit().putString("sync_uri", uri.toString()).putString("sync_name", name ?: "연동 파일").apply()
    }

    fun disable(context: Context) {
        uri(context)?.let { uri ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        prefs(context).edit().remove("sync_uri").remove("sync_name").apply()
    }

    /** 지운 기록이 남기는 표시. 내용은 비운다. */
    fun tombstone(memo: Memo, now: Long): Memo = memo.copy(
        text = "", eventAt = null, allDay = false, repeat = Repeat.NONE,
        calendarEventId = null, deleted = true, updatedAt = now,
    )

    /** 연동 파일과 맞추고, 결과를 사람이 읽을 말로 돌려준다. 화면 스레드에서 부르지 말 것. */
    fun sync(context: Context): String {
        val uri = uri(context) ?: return "연동 꺼짐"
        val resolver = context.contentResolver
        return sync(context, object : Io {
            override fun read(): String =
                resolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("연동 파일을 열 수 없습니다")

            override fun write(text: String) {
                // "wt": 기존 내용을 지우고 새로 쓴다. 이 방식을 모르는 저장소는 "w" 로 다시 시도한다.
                val out = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
                    ?: resolver.openOutputStream(uri, "w")
                    ?: error("연동 파일에 쓸 수 없습니다")
                out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            }
        })
    }

    @Synchronized
    fun sync(context: Context, io: Io): String = try {
        // 알아볼 수 없는 파일이면 여기서 멈춘다. 덮어쓰지 않는다.
        val remote = fromJson(io.read())
        val db = MemoDb.get(context)
        val local = db.allWithDeleted().associateBy { it.uid }
        var received = 0
        for (r in remote) {
            val mine = local[r.uid]
            if (mine != null && r.updatedAt <= mine.updatedAt) continue
            received++
            if (mine == null) {
                val saved = r.copy(id = db.insert(r))
                if (!saved.deleted) applyLocally(context, db, saved)
            } else if (r.deleted) {
                AlarmScheduler.cancel(context, mine.id)
                CalendarSync.remove(context, mine)
                db.update(r.copy(id = mine.id, calendarEventId = null))
            } else {
                applyLocally(context, db, r.copy(id = mine.id, calendarEventId = mine.calendarEventId))
            }
        }
        val merged = db.allWithDeleted()
        fun key(list: List<Memo>) = list.map { "${it.uid}:${it.updatedAt}" }.sorted()
        val sent = key(remote) != key(merged)
        if (sent) io.write(toJson(merged))
        val time = formatTime(System.currentTimeMillis())
        when {
            received > 0 -> "$time 연동 · 컴퓨터에서 온 변경 ${received}건"
            sent -> "$time 연동 · 이 휴대폰의 변경을 보냄"
            else -> "$time 연동 · 변경 없음"
        }
    } catch (e: Exception) {
        "연동 실패: ${e.message ?: e.javaClass.simpleName}"
    }

    /** 다른 기기에서 온 기록을 이 휴대폰에 반영한다: 저장, 알람, 캘린더. */
    private fun applyLocally(context: Context, db: MemoDb, memo: Memo) {
        val synced = CalendarSync.sync(context, memo)
        db.update(synced)
        AlarmScheduler.schedule(context, synced)
    }

    fun toJson(memos: List<Memo>): String {
        val array = JSONArray()
        for (m in memos) {
            array.put(
                JSONObject()
                    .put("uid", m.uid)
                    .put("text", m.text)
                    .put("createdAt", m.createdAt)
                    .put("updatedAt", m.updatedAt)
                    .put("category", m.category.name)
                    .put("eventAt", m.eventAt ?: JSONObject.NULL)
                    .put("allDay", m.allDay)
                    .put("alarmOn", m.alarmOn)
                    .put("repeat", m.repeat.name)
                    .put("deleted", m.deleted)
            )
        }
        return JSONObject().put("app", "malmemo").put("version", 1).put("memos", array).toString(1)
    }

    /** 빈 파일은 빈 목록. 말메모 연동 파일이 아니면 예외. */
    fun fromJson(text: String): List<Memo> {
        if (text.isBlank()) return emptyList()
        val root = JSONObject(text)
        require(root.optString("app") == "malmemo") { "말메모 연동 파일이 아닙니다" }
        val array = root.getJSONArray("memos")
        val list = ArrayList<Memo>(array.length())
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            val uid = o.optString("uid")
            if (uid.isEmpty()) continue
            list.add(
                Memo(
                    text = o.optString("text"),
                    createdAt = o.optLong("createdAt"),
                    category = Category.fromName(o.optString("category")),
                    eventAt = if (o.isNull("eventAt")) null else o.getLong("eventAt"),
                    allDay = o.optBoolean("allDay"),
                    alarmOn = o.optBoolean("alarmOn", true),
                    repeat = Repeat.fromName(o.optString("repeat")),
                    uid = uid,
                    updatedAt = o.optLong("updatedAt"),
                    deleted = o.optBoolean("deleted"),
                )
            )
        }
        return list
    }
}
