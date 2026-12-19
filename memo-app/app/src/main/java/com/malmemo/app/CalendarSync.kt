package com.malmemo.app

import android.Manifest
import android.accounts.Account
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import com.malmemo.core.Repeat
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 일정을 써 넣을 수 있는 휴대폰 캘린더 하나.
 * isGoogle 이 아니면 구글 캘린더로 올라가지 않는다. (휴대폰에만 있거나, 삼성·네이버 등 다른 계정의 캘린더)
 */
data class CalendarInfo(
    val id: Long,
    val name: String,
    val account: String,
    val isGoogle: Boolean,
    val accountType: String = "",
    /** 이 캘린더가 계정과 동기화되도록 켜져 있는지. */
    val synced: Boolean = true,
)

/** 연동이 실제로 어떻게 되어 있는지. 설정 화면에 그대로 보여 준다. */
data class CalendarStatus(
    val calendar: CalendarInfo?,
    /** 앱이 캘린더에 넣어 둔(지금도 캘린더에 있는) 일정 수 */
    val inCalendar: Int,
    /** 그중 구글 서버까지 올라간 일정 수 */
    val uploaded: Int,
    /** 넣었는데 캘린더에서 사라진 일정 수 */
    val missing: Int,
    /** 앞으로 남은 일정인데 아직 캘린더에 넣지 못한 수 */
    val notInserted: Int,
    val warnings: List<String>,
    val lastError: String?,
)

/**
 * 메모에서 만든 일정을 휴대폰 캘린더에 넣고, 고치고, 지운다.
 *
 * 이 앱은 인터넷을 쓰지 않는다. 휴대폰의 캘린더 저장소에만 쓰고, 구글 캘린더와 맞추는 일은
 * 휴대폰의 구글 계정 동기화가 한다. 앱은 쓴 직후 "지금 동기화해 달라"고 휴대폰에 요청만 한다.
 */
object CalendarSync {
    val permissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    private const val GOOGLE = "com.google"

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun hasPermission(context: Context): Boolean =
        permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun calendarId(context: Context): Long = prefs(context).getLong("calendar_id", -1)

    fun isEnabled(context: Context): Boolean = calendarId(context) >= 0 && hasPermission(context)

    fun calendarName(context: Context): String? =
        if (isEnabled(context)) prefs(context).getString("calendar_name", "") else null

    fun enable(context: Context, calendar: CalendarInfo) {
        prefs(context).edit()
            .putLong("calendar_id", calendar.id)
            .putString("calendar_name", calendar.name)
            .remove("calendar_error")
            .apply()
        // 고른 캘린더가 "동기화 안 함"·"숨김"으로 되어 있으면 일정이 구글로 올라가지도, 캘린더 앱에 보이지도 않는다.
        runCatching {
            val values = ContentValues().apply {
                put(Calendars.SYNC_EVENTS, 1)
                put(Calendars.VISIBLE, 1)
            }
            context.contentResolver.update(ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar.id), values, null, null)
        }
    }

    fun disable(context: Context) {
        prefs(context).edit().remove("calendar_id").remove("calendar_name").remove("calendar_error").apply()
    }

    private val calendarColumns = arrayOf(
        Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME,
        Calendars.ACCOUNT_TYPE, Calendars.IS_PRIMARY, Calendars.SYNC_EVENTS,
    )

    private fun queryCalendars(context: Context, selection: String, args: Array<String>?): List<Pair<CalendarInfo, Boolean>> {
        val found = ArrayList<Pair<CalendarInfo, Boolean>>()
        runCatching {
            context.contentResolver.query(Calendars.CONTENT_URI, calendarColumns, selection, args, null)?.use { c ->
                while (c.moveToNext()) {
                    val type = c.getString(3).orEmpty()
                    val info = CalendarInfo(
                        id = c.getLong(0),
                        name = c.getString(1) ?: "(이름 없음)",
                        account = c.getString(2).orEmpty(),
                        isGoogle = type == GOOGLE,
                        accountType = type,
                        synced = c.getInt(5) != 0,
                    )
                    found.add(info to (c.getInt(4) != 0))
                }
            }
        }
        return found
    }

    /** 일정을 써 넣을 수 있는 캘린더 목록. 구글 계정의 기본 캘린더가 맨 위. */
    fun writableCalendars(context: Context): List<CalendarInfo> {
        if (!hasPermission(context)) return emptyList()
        return queryCalendars(context, "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR}", null)
            .sortedWith(compareBy({ !it.first.isGoogle }, { !it.second })).map { it.first }
    }

    /** 지금 연동 중인 캘린더. 캘린더가 휴대폰에서 사라졌으면 null. */
    fun currentCalendar(context: Context): CalendarInfo? {
        if (!isEnabled(context)) return null
        return queryCalendars(context, "${Calendars._ID} = ?", arrayOf(calendarId(context).toString())).firstOrNull()?.first
    }

    /**
     * 메모의 일정을 캘린더에 맞춘다: 일정이 있으면 넣거나 고치고, 일정이 없어졌으면 지운다.
     * 캘린더 일정 ID 가 바뀐 메모를 돌려준다. 연동이 꺼져 있으면 아무것도 하지 않는다.
     */
    fun sync(context: Context, memo: Memo): Memo {
        if (!isEnabled(context)) return memo
        if (memo.eventAt == null || memo.deleted) {
            remove(context, memo)
            return memo.copy(calendarEventId = null)
        }
        return try {
            val resolver = context.contentResolver
            val existing = memo.calendarEventId
            val updated = existing != null &&
                resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, existing), values(memo, forUpdate = true), null, null) > 0
            val result = if (updated) memo else {
                // 처음 넣거나, 캘린더 쪽에서 이미 지워진 일정이면 새로 넣는다.
                val values = values(memo, forUpdate = false).apply { put(Events.CALENDAR_ID, calendarId(context)) }
                val uri = resolver.insert(Events.CONTENT_URI, values)
                    ?: error("캘린더가 일정을 받지 않았습니다")
                memo.copy(calendarEventId = ContentUris.parseId(uri))
            }
            prefs(context).edit().remove("calendar_error").apply()
            requestUpload(context)
            result
        } catch (e: Exception) {
            // 실패를 숨기지 않는다. 설정 화면에서 그대로 보여 준다.
            prefs(context).edit().putString("calendar_error", e.message ?: e.javaClass.simpleName).apply()
            memo
        }
    }

    /** 앱에서 일정을 지우거나 없앴을 때 캘린더에서도 지운다. */
    fun remove(context: Context, memo: Memo) {
        val id = memo.calendarEventId ?: return
        if (!hasPermission(context)) return
        runCatching {
            context.contentResolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, id), null, null)
        }
        requestUpload(context)
    }

    /**
     * 휴대폰에 "이 캘린더를 지금 계정과 동기화해 달라"고 요청한다.
     * 이렇게 하지 않으면 올라가는 시점을 휴대폰이 정하는데, 절전 중이거나 자동 동기화가 꺼져 있으면 한참 늦거나 아예 안 올라간다.
     */
    fun requestUpload(context: Context) {
        val calendar = currentCalendar(context) ?: return
        if (calendar.account.isEmpty() || calendar.accountType.isEmpty() ||
            calendar.accountType == CalendarContract.ACCOUNT_TYPE_LOCAL
        ) return
        runCatching {
            val extras = Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
                putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            }
            ContentResolver.requestSync(Account(calendar.account, calendar.accountType), CalendarContract.AUTHORITY, extras)
        }
    }

    /** 연동이 실제로 되어 있는지 캘린더를 직접 들여다보고 알려 준다. */
    fun status(context: Context, memos: List<Memo>, now: Long = System.currentTimeMillis()): CalendarStatus {
        val calendar = currentCalendar(context)
        val lastError = prefs(context).getString("calendar_error", null)
        val warnings = ArrayList<String>()
        if (calendar == null) {
            warnings += "연동한 캘린더가 휴대폰에서 사라졌습니다. 캘린더를 다시 골라 주세요."
        } else {
            if (!calendar.isGoogle) {
                warnings += "이 캘린더는 구글 계정의 캘린더가 아니어서 구글 캘린더에는 나타나지 않습니다. " +
                    "구글 캘린더에 넣으려면 '다른 캘린더 고르기'에서 '구글'이라고 적힌 캘린더를 고르세요."
            } else {
                if (!calendar.synced) warnings += "이 캘린더의 동기화가 꺼져 있습니다. 구글 캘린더 앱 > 설정에서 이 캘린더의 동기화를 켜 주세요."
                val autoSync = runCatching {
                    ContentResolver.getMasterSyncAutomatically() &&
                        ContentResolver.getSyncAutomatically(Account(calendar.account, calendar.accountType), CalendarContract.AUTHORITY)
                }.getOrDefault(true)
                if (!autoSync) {
                    warnings += "휴대폰의 구글 캘린더 자동 동기화가 꺼져 있습니다. " +
                        "설정 > 계정 > ${calendar.account} > 계정 동기화에서 '캘린더'를 켜 주세요."
                }
            }
        }

        val linked = memos.filter { it.calendarEventId != null }
        var inCalendar = 0
        var uploaded = 0
        if (linked.isNotEmpty() && hasPermission(context)) {
            runCatching {
                val ids = linked.joinToString(",") { it.calendarEventId.toString() }
                context.contentResolver.query(
                    Events.CONTENT_URI,
                    arrayOf(Events._ID, Events._SYNC_ID, Events.DIRTY, Events.DELETED),
                    "${Events._ID} IN ($ids)", null, null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        if (c.getInt(3) != 0) continue
                        inCalendar++
                        // 서버가 붙여 준 ID 가 있고 보낼 변경이 남아 있지 않으면 올라간 것이다.
                        if (!c.isNull(1) && c.getInt(2) == 0) uploaded++
                    }
                }
            }
        }
        val notInserted = memos.count { it.calendarEventId == null && it.isUpcoming(now) }
        return CalendarStatus(calendar, inCalendar, uploaded, linked.size - inCalendar, notInserted, warnings, lastError)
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
