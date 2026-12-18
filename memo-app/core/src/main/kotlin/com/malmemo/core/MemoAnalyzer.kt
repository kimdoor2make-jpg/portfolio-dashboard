package com.malmemo.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** 문장 하나를 읽어 분류와 일정을 한 번에 뽑아낸다. */
object MemoAnalyzer {
    data class Result(val category: Category, val eventAt: Long?, val allDay: Boolean, val repeat: Repeat)

    fun analyze(
        text: String,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Result {
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone)
        // 어떤 문장이 들어와도 기록 자체는 막지 않는다.
        val schedule = runCatching { ScheduleParser.parse(text, now) }.getOrNull()
        return Result(
            category = Classifier.classify(text, schedule != null),
            eventAt = schedule?.dateTime?.atZone(zone)?.toInstant()?.toEpochMilli(),
            allDay = schedule?.allDay ?: false,
            repeat = schedule?.repeat ?: Repeat.NONE,
        )
    }
}
