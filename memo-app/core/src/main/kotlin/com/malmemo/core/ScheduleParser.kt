package com.malmemo.core

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/** 문장에서 찾아낸 일정. allDay 이면 dateTime 은 그 날 0시. */
data class ParsedSchedule(val dateTime: LocalDateTime, val allDay: Boolean)

/**
 * 한국어 문장에서 날짜·시간 표현을 찾아 일정으로 바꾼다. 인터넷이 필요 없는 규칙 기반.
 *
 * 알아듣는 표현 예:
 *  - 오늘 / 내일 / 모레 / 글피, 3일 뒤, 2주 후, 이틀 뒤, 30분 뒤, 2시간 후
 *  - 이번 주 금요일, 다음 주 화요일, 금요일, 주말
 *  - 12월 25일, 2027년 1월 5일, 12/25, 다음 달 3일, 25일
 *  - 오후 3시, 3시 반, 15:30, 저녁 7시 20분, 세 시, 정오
 *
 * 이미 지나간 때(어제, 과거형 문장 등)는 일정으로 만들지 않는다.
 */
object ScheduleParser {

    private class DateHit(val date: LocalDate, val isTodayWord: Boolean = false, val bareWeekday: Boolean = false)
    private class TimeHit(val time: LocalTime, val ambiguous: Boolean, val dayAdd: Long)

    private val korNum = mapOf(
        "한" to 1, "두" to 2, "세" to 3, "네" to 4, "다섯" to 5, "여섯" to 6,
        "일곱" to 7, "여덟" to 8, "아홉" to 9, "열" to 10, "열한" to 11, "열두" to 12,
    )
    private val korDays = mapOf("하루" to 1L, "이틀" to 2L, "사흘" to 3L, "나흘" to 4L, "일주일" to 7L, "보름" to 15L)
    private const val WEEKDAYS = "월화수목금토일"
    private const val AFTER = "(?:뒤|후|있다가|이따가)(?!풀이)"
    private const val MER = "(오전|오후|아침|점심|낮|저녁|밤|새벽)"

    private val relHourRe = Regex("""(\d+|한|두|세|네|다섯)\s*시간\s*(?:(\d+)\s*분|(반))?\s*$AFTER""")
    private val relMinRe = Regex("""(\d+)\s*분\s*$AFTER""")

    private val fullDateRe = Regex("""(?<!\d)(\d{4})\s*[-./년]\s*(\d{1,2})\s*[-./월]\s*(\d{1,2})(?!\d)""")
    private val monthDayRe = Regex("""(?<!\d)(\d{1,2})\s*월\s*(\d{1,2})\s*일""")
    private val slashDateRe = Regex("""(?<![\d/])(\d{1,2})/(\d{1,2})(?![\d/])""")
    private val nextMonthDayRe = Regex("""다음\s*달\s*(\d{1,2})\s*일""")
    private val relDayRe = Regex("""(\d+)\s*(일|주일|주|달|개월)\s*$AFTER""")
    private val relDayWordRe = Regex("""(하루|이틀|사흘|나흘|일주일|보름)\s*$AFTER""")
    private val weekRe = Regex(
        """(이번|다음|다다음)\s*주(?:\s*([$WEEKDAYS])요일|\s*(말)|(?=\s|에|는|은|중|내|까지|부터|$))"""
    )
    private val weekendRe = Regex("주말")
    private val dayWordRe = Regex("""그저께|어제|오늘|내일|모레|글피""")
    private val bareWeekdayRe = Regex("""([$WEEKDAYS])요일""")
    private val bareDayRe = Regex(
        """(?<![\d월./-])(\d{1,2})일(?=$|[\s,.(]|에|날|까지|부터|은)(?!\s*(?:동안|간|전|뒤|후|째|정도|만에|이상|밖에|연속))"""
    )

    private val timeRe = Regex(
        """(?:$MER\s*)?((?<!\d)\d{1,2}|(?<![가-힣])(?:열한|열두|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열))\s*시(?!간)\s*(?:(\d{1,2})\s*분|(반))?"""
    )
    private val colonTimeRe = Regex("""(?:$MER\s*)?(?<![\d:])(\d{1,2}):(\d{2})(?![\d:])""")
    private val periodRe = Regex("""(아침|점심|저녁|밤)(?=에|때|\s|$)""")

    fun parse(raw: String, now: LocalDateTime): ParsedSchedule? {
        val text = normalize(raw)
        val base = now.withSecond(0).withNano(0)
        val today = base.toLocalDate()

        relative(text, base)?.let { return ParsedSchedule(it, false) }

        val dateHit = findDate(text, today)
        var timeHit = findTime(text)
        if (timeHit == null && dateHit != null) timeHit = findPeriod(text)

        if (dateHit != null) {
            if (dateHit.date.isBefore(today)) return null
            if (timeHit == null) {
                // "오늘 ~" 만 있는 문장은 그냥 오늘의 기록으로 본다.
                if (dateHit.isTodayWord) return null
                return ParsedSchedule(dateHit.date.atStartOfDay(), true)
            }
            var dt = dateHit.date.atTime(timeHit.time).plusDays(timeHit.dayAdd)
            if (!dt.isAfter(base) && dateHit.date == today) {
                if (dateHit.bareWeekday) {
                    dt = dt.plusWeeks(1) // 오늘과 같은 요일인데 시각이 지났으면 다음 주
                } else if (timeHit.ambiguous && timeHit.time.hour < 12 && dt.plusHours(12).isAfter(base)) {
                    dt = dt.plusHours(12)
                }
            }
            return if (dt.isAfter(base)) ParsedSchedule(dt, false) else null
        }

        if (timeHit != null) {
            if (isPastTense(text)) return null
            var dt = today.atTime(timeHit.time).plusDays(timeHit.dayAdd)
            if (!dt.isAfter(base)) {
                dt = if (timeHit.ambiguous && timeHit.time.hour < 12 && dt.plusHours(12).isAfter(base)) {
                    dt.plusHours(12)
                } else {
                    dt.plusDays(1)
                }
            }
            return ParsedSchedule(dt, false)
        }
        return null
    }

    private fun normalize(raw: String): String = raw
        .replace("내일모레", "모레")
        .replace("낼모레", "모레")
        .replace(Regex("""(?<![가-힣])낼(?=\s|$)"""), "내일")
        .replace("담주", "다음 주")
        .replace("담달", "다음 달")
        .replace(Regex("""([$WEEKDAYS])욜"""), "$1요일")

    private fun num(s: String): Int? = s.toIntOrNull() ?: korNum[s]

    /** "30분 뒤", "2시간 반 후" 처럼 지금부터 얼마 뒤인지 말한 경우. */
    private fun relative(text: String, base: LocalDateTime): LocalDateTime? {
        relHourRe.find(text)?.let { m ->
            val hours = num(m.groupValues[1]) ?: return@let
            val minutes = when {
                m.groupValues[2].isNotEmpty() -> m.groupValues[2].toInt()
                m.groupValues[3].isNotEmpty() -> 30
                else -> 0
            }
            return base.plusHours(hours.toLong()).plusMinutes(minutes.toLong())
        }
        relMinRe.find(text)?.let { m ->
            return base.plusMinutes(m.groupValues[1].toLong())
        }
        return null
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? = try {
        LocalDate.of(year, month, day)
    } catch (e: DateTimeException) {
        null
    }

    private fun findDate(text: String, today: LocalDate): DateHit? {
        fullDateRe.find(text)?.let { m ->
            safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                ?.let { return DateHit(it) }
        }
        (monthDayRe.find(text) ?: slashDateRe.find(text))?.let { m ->
            safeDate(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())?.let { d ->
                // 지난 지 두 달이 넘은 날짜는 내년 날짜로 본다. 최근에 지난 날짜는 지난 일의 기록.
                return DateHit(if (d.isBefore(today.minusDays(60))) d.plusYears(1) else d)
            }
        }
        nextMonthDayRe.find(text)?.let { m ->
            val next = today.plusMonths(1)
            safeDate(next.year, next.monthValue, m.groupValues[1].toInt())?.let { return DateHit(it) }
        }
        relDayRe.find(text)?.let { m ->
            val n = m.groupValues[1].toLong()
            val d = when (m.groupValues[2]) {
                "일" -> today.plusDays(n)
                "주", "주일" -> today.plusWeeks(n)
                else -> today.plusMonths(n)
            }
            return DateHit(d)
        }
        relDayWordRe.find(text)?.let { m ->
            return DateHit(today.plusDays(korDays.getValue(m.groupValues[1])))
        }
        weekRe.find(text)?.let { m ->
            val weeks = when (m.groupValues[1]) {
                "이번" -> 0L
                "다음" -> 1L
                else -> 2L
            }
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(weeks)
            when {
                m.groupValues[2].isNotEmpty() ->
                    return DateHit(monday.plusDays(WEEKDAYS.indexOf(m.groupValues[2]).toLong()))
                m.groupValues[3].isNotEmpty() -> return DateHit(monday.plusDays(5))
                weeks > 0 -> return DateHit(monday)
                else -> Unit // "이번 주" 만으로는 날짜를 정할 수 없다.
            }
        }
        dayWordRe.find(text)?.let { m ->
            return when (m.value) {
                "그저께" -> DateHit(today.minusDays(2))
                "어제" -> DateHit(today.minusDays(1))
                "오늘" -> DateHit(today, isTodayWord = true)
                "내일" -> DateHit(today.plusDays(1))
                "모레" -> DateHit(today.plusDays(2))
                else -> DateHit(today.plusDays(3))
            }
        }
        if (weekendRe.containsMatchIn(text)) {
            val d = if (today.dayOfWeek == DayOfWeek.SUNDAY) today
            else today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            return DateHit(d)
        }
        bareWeekdayRe.find(text)?.let { m ->
            val dow = DayOfWeek.of(WEEKDAYS.indexOf(m.groupValues[1]) + 1)
            return DateHit(today.with(TemporalAdjusters.nextOrSame(dow)), bareWeekday = true)
        }
        bareDayRe.find(text)?.let { m ->
            val day = m.groupValues[1].toInt()
            val thisMonth = safeDate(today.year, today.monthValue, day)
            if (thisMonth != null && !thisMonth.isBefore(today)) return DateHit(thisMonth)
            val next = today.plusMonths(1)
            safeDate(next.year, next.monthValue, day)?.let { return DateHit(it) }
        }
        return null
    }

    private fun findTime(text: String): TimeHit? {
        for (m in timeRe.findAll(text)) {
            val hour = num(m.groupValues[2]) ?: continue
            val minute = when {
                m.groupValues[3].isNotEmpty() -> m.groupValues[3].toInt()
                m.groupValues[4].isNotEmpty() -> 30
                else -> 0
            }
            resolve(m.groupValues[1], hour, minute)?.let { return it }
        }
        for (m in colonTimeRe.findAll(text)) {
            resolve(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let { return it }
        }
        if (text.contains("정오")) return TimeHit(LocalTime.NOON, false, 0)
        if (text.contains("자정")) return TimeHit(LocalTime.MIDNIGHT, false, 1)
        return null
    }

    /** "내일 저녁에" 처럼 시각 없이 때만 말한 경우의 기본 시각. */
    private fun findPeriod(text: String): TimeHit? {
        val m = periodRe.find(text) ?: return null
        val hour = when (m.groupValues[1]) {
            "아침" -> 8
            "점심" -> 12
            "저녁" -> 19
            else -> 21
        }
        return TimeHit(LocalTime.of(hour, 0), false, 0)
    }

    private fun resolve(meridiem: String, h: Int, minute: Int): TimeHit? {
        if (h > 24 || minute > 59) return null
        if (h == 24) return if (minute == 0) TimeHit(LocalTime.MIDNIGHT, false, 1) else null
        var dayAdd = 0L
        var ambiguous = false
        val hour = when (meridiem) {
            "" -> when {
                h == 0 || h >= 12 -> h
                h in 1..7 -> { ambiguous = true; h + 12 }   // "3시" 는 보통 오후 3시
                else -> { ambiguous = true; h }              // "9시" 는 보통 오전 9시
            }
            "오전", "아침", "새벽" -> if (h == 12) 0 else h
            "오후", "저녁" -> if (h < 12) h + 12 else h
            "낮", "점심" -> if (h in 1..6) h + 12 else h
            else -> when { // 밤
                h == 12 -> { dayAdd = 1; 0 }
                h in 6..11 -> h + 12
                else -> h
            }
        }
        return TimeHit(LocalTime.of(hour, minute), ambiguous, dayAdd)
    }

    /** "~했다", "~먹었어요" 처럼 과거형으로 끝나는 문장인지. ("있다", "~겠다" 는 제외) */
    private fun isPastTense(text: String): Boolean {
        val t = text.trimEnd(' ', '.', '!', '?', '~', 'ㅋ', 'ㅎ', 'ㅠ', 'ㅜ', '\n')
        val suffix = listOf("습니다", "어요", "는데", "다", "어", "음", "네", "지")
            .firstOrNull { t.endsWith(it) } ?: return false
        val stem = t.dropLast(suffix.length)
        val last = stem.lastOrNull() ?: return false
        if (last !in '가'..'힣' || last == '있' || last == '겠') return false
        return (last.code - 0xAC00) % 28 == 20 // 받침 ㅆ
    }
}
