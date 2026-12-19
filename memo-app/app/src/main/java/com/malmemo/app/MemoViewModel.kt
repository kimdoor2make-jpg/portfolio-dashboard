package com.malmemo.app

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.malmemo.core.MemoAnalyzer
import com.malmemo.core.Recurrence
import com.malmemo.core.Repeat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class MemoViewModel(app: Application) : AndroidViewModel(app) {
    private val db = MemoDb.get(app)

    /** 최신순 전체 기록. */
    var memos by mutableStateOf(db.all())
        private set

    var leadMinutes by mutableIntStateOf(Settings.leadMinutes(app))
        private set

    /** 새 문장을 기록한다. 분류와 일정은 문장을 읽어 스스로 정한다. */
    fun add(text: String) {
        val now = System.currentTimeMillis()
        val result = MemoAnalyzer.analyze(text, now)
        val memo = Memo(
            text = text.trim(),
            createdAt = now,
            category = result.category,
            eventAt = result.eventAt,
            allDay = result.allDay,
            repeat = result.repeat,
            uid = UUID.randomUUID().toString(),
            updatedAt = now,
        )
        val saved = memo.copy(id = db.insert(memo))
        AlarmScheduler.schedule(getApplication(), saved)
        syncCalendar(saved)
        reload()
        syncFile()
    }

    fun update(memo: Memo) {
        val synced = CalendarSync.sync(getApplication(), memo.copy(updatedAt = System.currentTimeMillis()))
        db.update(synced)
        AlarmScheduler.schedule(getApplication(), synced)
        reload()
        syncFile()
    }

    fun delete(memo: Memo) {
        AlarmScheduler.cancel(getApplication(), memo.id)
        CalendarSync.remove(getApplication(), memo)
        db.update(FileSync.tombstone(memo, System.currentTimeMillis()))
        reload()
        syncFile()
    }

    // ---- 컴퓨터와 연동 (연동 파일) ----

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** 연동 파일 이름. 연동을 껐으면 null. */
    var syncFileName by mutableStateOf(FileSync.fileName(app))
        private set

    /** 마지막 연동 결과를 사람이 읽을 말로. */
    var syncMessage by mutableStateOf<String?>(null)
        private set

    fun enableFileSync(uri: Uri) {
        FileSync.enable(getApplication(), uri)
        syncFileName = FileSync.fileName(getApplication())
        syncFile()
    }

    fun disableFileSync() {
        FileSync.disable(getApplication())
        syncFileName = null
        syncMessage = null
    }

    /** 연동 파일과 맞춘다. 파일을 읽고 쓰는 일은 느릴 수 있어 화면 밖에서 한다. */
    fun syncFile() {
        val app = getApplication<Application>()
        if (!FileSync.isEnabled(app)) return
        io.execute {
            val message = FileSync.sync(app)
            main.post {
                syncMessage = message
                reload()
            }
        }
    }

    override fun onCleared() {
        io.shutdown()
    }

    /** 연동 중인 캘린더 이름. 연동을 껐으면 null. */
    var calendarName by mutableStateOf(CalendarSync.calendarName(app))
        private set

    /**
     * 캘린더 연동을 켠다. 앞으로 남은 일정은 지금 바로 캘린더에 넣는다.
     * 다른 캘린더로 바꾸는 경우에는 먼저 넣어 둔 일정을 옛 캘린더에서 지우고 새 캘린더에 다시 넣는다.
     */
    fun enableCalendar(calendar: CalendarInfo) {
        val app = getApplication<Application>()
        val previous = CalendarSync.calendarId(app)
        if (previous >= 0 && previous != calendar.id) {
            db.all().filter { it.calendarEventId != null }.forEach {
                CalendarSync.remove(app, it)
                db.update(it.copy(calendarEventId = null))
            }
        }
        CalendarSync.enable(app, calendar)
        calendarName = CalendarSync.calendarName(app)
        resyncCalendar()
    }

    /** 캘린더에 빠진 일정(아직 못 넣었거나 캘린더에서 사라진 것)을 다시 넣고, 구글로 올려 달라고 요청한다. */
    fun resyncCalendar() {
        val app = getApplication<Application>()
        val now = System.currentTimeMillis()
        db.all().filter { it.isUpcoming(now) }.forEach { syncCalendar(it) }
        CalendarSync.requestUpload(app)
        reload()
    }

    fun calendarStatus(): CalendarStatus = CalendarSync.status(getApplication(), memos)

    /** 연동을 끈다. 이미 캘린더에 들어간 일정은 그대로 둔다. */
    fun disableCalendar() {
        CalendarSync.disable(getApplication())
        calendarName = null
    }

    private fun syncCalendar(memo: Memo) {
        val synced = CalendarSync.sync(getApplication(), memo)
        if (synced.calendarEventId != memo.calendarEventId) db.update(synced)
    }

    fun changeLeadMinutes(minutes: Int) {
        Settings.setLeadMinutes(getApplication(), minutes)
        leadMinutes = minutes
        AlarmScheduler.rescheduleAll(getApplication())
    }

    private fun reload() {
        memos = db.all()
    }
}

// ---- 날짜·시간 표시 도우미 ----

private val KO: Locale = Locale.KOREAN
private val dayFormat = DateTimeFormatter.ofPattern("M월 d일 EEEE", KO)
private val dayWithYearFormat = DateTimeFormatter.ofPattern("yyyy년 M월 d일 EEEE", KO)
private val shortDayFormat = DateTimeFormatter.ofPattern("M월 d일 (E)", KO)
private val timeFormat = DateTimeFormatter.ofPattern("a h:mm", KO)

fun toLocalDateTime(millis: Long): LocalDateTime =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

fun toMillis(dateTime: LocalDateTime): Long =
    dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

fun formatDay(date: LocalDate, today: LocalDate = LocalDate.now()): String {
    val base = if (date.year == today.year) date.format(dayFormat) else date.format(dayWithYearFormat)
    return when (ChronoUnit.DAYS.between(today, date)) {
        0L -> "오늘 · $base"
        1L -> "내일 · $base"
        -1L -> "어제 · $base"
        else -> base
    }
}

fun startOfDay(millis: Long): Long = toMillis(toLocalDateTime(millis).toLocalDate().atStartOfDay())

/** afterMillis 보다 뒤에 오는 이 일정의 첫 회차. 반복이 아니면 원래 시각 하나뿐이다. */
fun Memo.occurrenceAfter(afterMillis: Long): Long? {
    val anchor = eventAt ?: return null
    return Recurrence.next(toLocalDateTime(anchor), repeat, toLocalDateTime(afterMillis))?.let(::toMillis)
}

/** 화면에 보여 줄 일정 시각. 반복 일정은 다가오는 회차, 아니면 원래 시각. */
fun Memo.displayEventAt(now: Long): Long? =
    if (repeat == Repeat.NONE) eventAt
    else occurrenceAfter(if (allDay) startOfDay(now) - 1 else now - 1)

/** 아직 지나지 않은 일정인지. 하루 종일 일정은 그 날이 끝날 때까지. */
fun Memo.isUpcoming(now: Long): Boolean {
    val at = displayEventAt(now) ?: return false
    return if (allDay) at >= startOfDay(now) else at >= now
}

fun formatTime(millis: Long): String = toLocalDateTime(millis).format(timeFormat)

fun formatEvent(eventAt: Long, allDay: Boolean): String {
    val dt = toLocalDateTime(eventAt)
    val day = dt.format(shortDayFormat)
    return if (allDay) "$day 하루 종일" else "$day ${dt.format(timeFormat)}"
}

/** 반복 일정이면 앞에 주기를 붙인다. 예: "🔁 매주 · 12월 21일 (월) 오전 10:00" */
fun formatSchedule(eventAt: Long, allDay: Boolean, repeat: Repeat): String =
    (if (repeat == Repeat.NONE) "" else "🔁 ${repeat.label} · ") + formatEvent(eventAt, allDay)

/** 일정 탭 머리글에 붙는 "D-3" 같은 표시. 오늘·내일은 머리글에 이미 적혀 있으므로 붙이지 않는다. */
fun dDay(date: LocalDate, today: LocalDate = LocalDate.now()): String? {
    val days = ChronoUnit.DAYS.between(today, date)
    return if (days > 1) "D-$days" else null
}
