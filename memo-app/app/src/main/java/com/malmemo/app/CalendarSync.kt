package com.malmemo.app

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import com.malmemo.core.Repeat
import java.time.ZoneId
import java.time.ZoneOffset

data class CalendarInfo(val id: Long, val name: String, val account: String, val isGoogle: Boolean)

/**
 * 메모에서 만든 일정을 휴대폰 캘린더에 넣고, 고치고, 지운다.
 *
 * 이 앱은 인터넷을 쓰지 않는다. 휴대폰의 캘린더 저장소에만 쓰고,
 * 구글 캘린더와 맞추는 일은 휴대폰의 구글 계정 동기화가 (인터넷이 될 때) 알아서 한다.
 */
object CalendarSync {
    val permissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun hasPermission(context: Context): Boolean =
        permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun calendarId(context: Context): Long = prefs(context).getLong("calendar_id", -1)

    fun isEnabled(context: Context): Boolean = calendarId(context) >= 0 && hasPermission(context)

    fun calendarName(context: Context): String? =
        if (isEnabled(context)) prefs(context).getString("calendar_name", "") else null

    fun enable(context: Context, calendar: CalendarInfo) {
        prefs(context).edit()
            .putLong("calendar_id", calendar.id)
            .putString("calendar_name", calendar.name)
            .apply()
    }

    fun disable(context: Context) {
        prefs(context).edit().remove("calendar_id").remove("calendar_name").apply()
    }

    /** 일정을 써 넣을 수 있는 캘린더 목록. 구글 계정의 기본 캘린더가 맨 위. */
    fun writableCalendars(context: Context): List<CalendarInfo> {
        if (!hasPermission(context)) return emptyList()
        val found = ArrayList<Pair<CalendarInfo, Boolean>>()
        runCatching {
            context.contentResolver.query(
                Calendars.CONTENT_URI,
                arrayOf(
                    Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME,
                    Calendars.ACCOUNT_TYPE, Calendars.IS_PRIMARY,
                ),
                "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR}",
                null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val info = CalendarInfo(
                        id = c.getLong(0),
                        name = c.getString(1) ?: "(이름 없음)",
                        account = c.getString(2).orEmpty(),
                        isGoogle = c.getString(3) == "com.google",
                    )
                    found.add(info to (c.getInt(4) != 0))
                }
            }
        }
        return found.sortedWith(compareBy({ !it.first.isGoogle }, { !it.second })).map { it.first }
    }

    /**
     * 메모의 일정을 캘린더에 맞춘다: 일정이 있으면 넣거나 고치고, 일정이 없어졌으면 지운다.
     * 캘린더 일정 ID 가 바뀐 메모를 돌려준다. 연동이 꺼져 있으면 아무것도 하지 않는다.
     */
    fun sync(context: Context, memo: Memo): Memo {
        if (!isEnabled(context)) return memo
        if (memo.eventAt == null) {
            remove(context, memo)
            return memo.copy(calendarEventId = null)
        }
        return runCatching {
            val resolver = context.contentResolver
            val existing = memo.calendarEventId
            if (existing != null) {
                val uri = ContentUris.withAppendedId(Events.CONTENT_URI, existing)
                if (resolver.update(uri, values(memo, forUpdate = true), null, null) > 0) return memo
                // 캘린더 쪽에서 이미 지워진 일정이면 새로 넣는다.
            }
            val values = values(memo, forUpdate = false).apply { put(Events.CALENDAR_ID, calendarId(context)) }
            val uri = resolver.insert(Events.CONTENT_URI, values)
            memo.copy(calendarEventId = uri?.let(ContentUris::parseId))
        }.getOrDefault(memo)
    }

    /** 앱에서 일정을 지우거나 없앴을 때 캘린더에서도 지운다. */
    fun remove(context: Context, memo: Memo) {
        val id = memo.calendarEventId ?: return
        if (!hasPermission(context)) return
        runCatching {
            context.contentResolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, id), null, null)
        }
    }

    fun rrule(repeat: Repeat): String? = when (repeat) {
        Repeat.NONE -> null
        Repeat.DAILY -> "FREQ=DAILY"
        Repeat.WEEKDAYS -> "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"
        Repeat.WEEKLY -> "FREQ=WEEKLY"
        Repeat.MONTHLY -> "FREQ=MONTHLY"
        Repeat.YEARLY -> "FREQ=YEARLY"
    }

    private fun values(memo: Memo, forUpdate: Boolean) = ContentValues().apply {
        val eventAt = memo.eventAt!!
        put(Events.TITLE, memo.text.lineSequence().first().take(80))
        put(Events.DESCRIPTION, memo.text + "\n\n(말메모에서 만든 일정)")
        val start: Long
        val end: Long
        val duration: String
        if (memo.allDay) {
            // 하루 종일 일정은 UTC 자정 기준으로 적는 것이 캘린더의 규칙.
            start = toLocalDateTime(eventAt).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            end = start + 24 * 3_600_000L
            duration = "P1D"
            put(Events.ALL_DAY, 1)
            put(Events.EVENT_TIMEZONE, "UTC")
        } else {
            start = eventAt
            end = start + 3_600_000L
            duration = "PT1H"
            put(Events.ALL_DAY, 0)
            put(Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
        }
        put(Events.DTSTART, start)
        val rule = rrule(memo.repeat)
        if (rule == null) {
            put(Events.DTEND, end)
            if (forUpdate) {
                putNull(Events.DURATION)
                putNull(Events.RRULE)
            }
        } else {
            // 반복 일정은 끝 시각 대신 길이와 반복 규칙을 적는다.
            put(Events.DURATION, duration)
            put(Events.RRULE, rule)
            if (forUpdate) putNull(Events.DTEND)
        }
    }
}
