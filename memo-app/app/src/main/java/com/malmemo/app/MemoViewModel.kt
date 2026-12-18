package com.malmemo.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.malmemo.core.MemoAnalyzer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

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
        )
        val saved = memo.copy(id = db.insert(memo))
        AlarmScheduler.schedule(getApplication(), saved)
        reload()
    }

    fun update(memo: Memo) {
        db.update(memo)
        AlarmScheduler.schedule(getApplication(), memo)
        reload()
    }

    fun delete(memo: Memo) {
        AlarmScheduler.cancel(getApplication(), memo.id)
        db.delete(memo.id)
        reload()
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

fun formatTime(millis: Long): String = toLocalDateTime(millis).format(timeFormat)

fun formatEvent(eventAt: Long, allDay: Boolean): String {
    val dt = toLocalDateTime(eventAt)
    val day = dt.format(shortDayFormat)
    return if (allDay) "$day 하루 종일" else "$day ${dt.format(timeFormat)}"
}

/** 일정 탭 머리글에 붙는 "D-3" 같은 표시. 오늘·내일은 머리글에 이미 적혀 있으므로 붙이지 않는다. */
fun dDay(date: LocalDate, today: LocalDate = LocalDate.now()): String? {
    val days = ChronoUnit.DAYS.between(today, date)
    return if (days > 1) "D-$days" else null
}
