package com.malmemo.core

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** 일정이 되풀이되는 주기. DB에는 name 으로 저장한다. */
enum class Repeat(val label: String) {
    NONE("반복 없음"),
    DAILY("매일"),
    WEEKDAYS("평일"),
    WEEKLY("매주"),
    MONTHLY("매달"),
    YEARLY("매년");

    companion object {
        fun fromName(name: String?): Repeat = entries.firstOrNull { it.name == name } ?: NONE
    }
}

/**
 * 문장에서 찾아낸 일정. allDay 이면 dateTime 은 그 날 0시.
 * 반복 일정이면 dateTime 은 첫 번째 회차.
 */
data class ParsedSchedule(val dateTime: LocalDateTime, val allDay: Boolean, val repeat: Repeat = Repeat.NONE)

object Recurrence {
    /**
     * anchor 에서 시작해 repeat 주기로 되풀이되는 회차 가운데 after 보다 뒤인 첫 회차.
     * 반복이 아니면 anchor 가 after 보다 뒤일 때만 anchor.
     */
    fun next(anchor: LocalDateTime, repeat: Repeat, after: LocalDateTime): LocalDateTime? {
        if (repeat == Repeat.NONE) return if (anchor.isAfter(after)) anchor else null
        val unit = when (repeat) {
            Repeat.DAILY, Repeat.WEEKDAYS -> ChronoUnit.DAYS
            Repeat.WEEKLY -> ChronoUnit.WEEKS
            Repeat.MONTHLY -> ChronoUnit.MONTHS
            else -> ChronoUnit.YEARS
        }
        var k = maxOf(0L, unit.between(anchor, after) - 1)
        while (true) {
            val candidate = anchor.plus(k, unit)
            val weekdayOk = repeat != Repeat.WEEKDAYS || candidate.dayOfWeek < DayOfWeek.SATURDAY
            if (candidate.isAfter(after) && weekdayOk) return candidate
            k++
        }
    }
}

/**
 * 한국어 문장에서 날짜·시간 표현을 찾아 일정으로 바꾼다. 인터넷이 필요 없는 규칙 기반.
 *
 * 알아듣는 표현 예:
 *  - 오늘 / 내일 / 모레 / 글피, 3일 뒤, 2주 후, 이틀 뒤, 30분 뒤, 2시간 후
 *  - 이번 주 금요일, 다음 주 화요일, 금요일, 주말
 *  - 12월 25일, 2027년 1월 5일, 12/25, 다음 달 3일, 25일
 *  - 오후 3시, 3시 반, 15:30, 저녁 7시 20분, 세 시, 정오
 *  - 반복: 매일 8시, 평일마다 7시, 매주 월요일 10시, 금요일마다, 매달 25일, 매년 3월 5일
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

    private val relHourRe = Regex("""((?<!\d)\d{1,3}|한|두|세|네|다섯)\s*시간\s*(?:(\d+)\s*분|(반))?\s*$AFTER""")
    private val relMinRe = Regex("""(?<!\d)(\d{1,4})\s*분\s*$AFTER""")

    private val fullDateRe = Regex("""(?<!\d)(\d{4})\s*[-./년]\s*(\d{1,2})\s*[-./월]\s*(\d{1,2})(?!\d)""")
    private val monthDayRe = Regex("""(?<!\d)(\d{1,2})\s*월\s*(\d{1,2})\s*일""")
    private val slashDateRe = Regex("""(?<![\d/])(\d{1,2})/(\d{1,2})(?![\d/])""")
    private val nextMonthDayRe = Regex("""다음\s*달\s*(\d{1,2})\s*일""")
    private val relDayRe = Regex("""(?<!\d)(\d{1,3})\s*(일|주일|주|달|개월)\s*$AFTER""")
    private val relDayWordRe = Regex("""(하루|이틀|사흘|나흘|일주일|보름)\s*$AFTER""")
    private val relMonthWordRe = Regex("""(?<![가-힣])(한|두|세|네)\s*달\s*$AFTER""")
    private val weekRe = Regex(
        """(이번|다음|다다음)\s*주(?:\s*([$WEEKDAYS])요일|\s*(말)|(?=\s|에|는|은|중|내|까지|부터|$))"""
    )
    private val weekendRe = Regex("주말")
    private val dayWordRe = Regex("""그저께|어제|오늘|내일|모레|글피""")
    private val bareWeekdayRe = Regex("""([$WEEKDAYS])요일""")
    private val bareDayRe = Regex(
        """(?<![\d./-])(?<!월\s{0,2})(\d{1,2})일(?=$|[\s,.(]|에|날|까지|부터|은)(?!\s*(?:동안|간|전|뒤|후|째|정도|만에|이상|밖에|연속))"""
    )

    private val timeRe = Regex(
        """(?:$MER\s*)?((?<!\d)\d{1,2}|(?<![가-힣])(?:열한|열두|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열))\s*시(?!간)\s*(?:(\d{1,2})\s*분|(반))?"""
    )
    private val colonTimeRe = Regex("""(?:$MER\s*)?(?<![\d:])(\d{1,2}):(\d{2})(?![\d:])""")
    private val periodRe = Regex("""(오전|오후|아침|점심|저녁|밤)(?=에|때|\s|$)""")

    private val weekdaysRepeatRe = Regex("""(?:평일|주중)\s*(?:마다|매일|에는)|매일\s*평일""")
    private val yearlyRe = Regex("""매년|해마다|매해""")
    private val monthlyRe = Regex("""매달|매월|달마다""")
    private val monthlyDayRe = Regex("""(?:매달|매월|달마다)\s*(\d{1,2})\s*일""")
    private val weeklyRe = Regex("""매주|주마다|[$WEEKDAYS]요일\s*마다""")
    private val dailyRe = Regex("""매일|날마다|맨날""")

    fun parse(raw: String, now: LocalDateTime): ParsedSchedule? {
        val text = normalize(raw)
        val base = now.withSecond(0).withNano(0)
        val today = base.toLocalDate()

        val repeat = findRepeat(text)
        if (repeat != Repeat.NONE) return parseRepeating(text, base, repeat)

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

    private fun findRepeat(text: String): Repeat = when {
        weekdaysRepeatRe.containsMatchIn(text) -> Repeat.WEEKDAYS
        yearlyRe.containsMatchIn(text) -> Repeat.YEARLY
        monthlyRe.containsMatchIn(text) -> Repeat.MONTHLY
        weeklyRe.containsMatchIn(text) -> Repeat.WEEKLY
        dailyRe.containsMatchIn(text) -> Repeat.DAILY
        else -> Repeat.NONE
    }

    /** "매주 월요일 10시" 같은 반복 일정. 결과의 dateTime 은 앞으로 올 첫 회차. */
    private fun parseRepeating(text: String, base: LocalDateTime, repeat: Repeat): ParsedSchedule? {
        if (isPastTense(text)) return null
        val today = base.toLocalDate()
        val timeHit = findTime(text) ?: findPeriod(text)
        val startDate: LocalDate = when (repeat) {
            Repeat.DAILY, Repeat.WEEKDAYS -> today
            // 요일도 시각도 없는 "매주 ~" 는 언제인지 알 수 없다.
            Repeat.WEEKLY -> findDate(text, today)?.date ?: if (timeHit != null) today else return null
            Repeat.MONTHLY -> {
                val day = monthlyDayRe.find(text)?.groupValues?.get(1)?.toInt()
                val next = today.plusMonths(1)
                if (day != null) {
                    safeDate(today.year, today.monthValue, day)
                        ?: safeDate(next.year, next.monthValue, day)
                        ?: return null
                } else {
                    findDate(text, today)?.date ?: return null
                }
            }
            else -> findDate(text, today)?.date ?: return null
        }
        val allDay = timeHit == null
        val anchor = if (timeHit != null) startDate.atTime(timeHit.time).plusDays(timeHit.dayAdd)
        else startDate.atStartOfDay()
        // 시각이 있으면 지금보다 뒤, 하루 종일이면 오늘부터.
        val after = if (allDay) today.atStartOfDay().minusSeconds(1) else base
        val first = Recurrence.next(anchor, repeat, after) ?: return null
        return ParsedSchedule(first, allDay, repeat)
    }

    private fun normalize(raw: String): String = spokenNumbers(
        raw
            .replace(Regex("""(?:내일|낼)\s*모레"""), "모레")
            .replace(Regex("""(?<![가-힣])낼(?=\s|$)"""), "내일")
            .replace("담주", "다음 주")
            .replace("담달", "다음 달")
            .replace(Regex("""([$WEEKDAYS])욜"""), "$1요일")
    )

    // ---- 말로 입력한 문장: 한글로 받아 적힌 숫자를 아라비아 숫자로 ----
    // 음성 인식은 "십이월 이십오일", "오후세시 삼십분", "삼십분 뒤" 처럼 숫자를 한글로 적어 줄 때가 많다.
    // 날짜·시간 단위 바로 앞에 붙은 것만 바꾼다. ("오일 교환", "이분" 같은 낱말은 건드리지 않는다)

    private const val SINO = "[일이삼사오육칠팔구십]"
    private const val NATIVE_HOUR = "(?:열한|열두|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열)"
    private val sinoDigit = mapOf('일' to 1, '이' to 2, '삼' to 3, '사' to 4, '오' to 5, '육' to 6, '칠' to 7, '팔' to 8, '구' to 9)
    private val sinoShape = Regex("""(?:([이삼사오육칠팔구])?(십))?([일이삼사오육칠팔구])?""")

    private val gluedMeridiemRe = Regex("""$MER(?=$NATIVE_HOUR\s*시(?!간))""")
    private val spokenMonthDayRe = Regex("""(?<![가-힣\d])(시|유|$SINO{1,2}|\d{1,2})\s*월\s*($SINO{1,3}|\d{1,2})\s*일""")
    private val spokenMinuteAfterHourRe = Regex("""시\s*($SINO{1,3})\s*분""")
    private val spokenRelMinuteRe = Regex("""(?<![가-힣])($SINO{1,3})\s*분(?=\s*(?:뒤|후|있다가|이따가))""")
    private val spokenRelDayRe = Regex("""(?<![가-힣])($SINO{1,3})\s*(일|주일|주|개월)(?=\s*(?:뒤|후))""")
    private val spokenDayRe = Regex("""(?<![가-힣])($SINO{2,3})\s*일(?=$|[\s,.(]|에|날|까지|부터|은)""")

    /** "이십오" → 25, "시"(시월) → 10, "유"(유월) → 6, "12" → 12. 숫자가 아니면 null. */
    private fun sino(s: String): Int? {
        s.toIntOrNull()?.let { return it }
        if (s == "시") return 10
        if (s == "유") return 6
        if (s.isEmpty()) return null
        val m = sinoShape.matchEntire(s) ?: return null
        val tens = if (m.groupValues[2].isEmpty()) 0 else (m.groupValues[1].firstOrNull()?.let { sinoDigit[it] } ?: 1) * 10
        val ones = m.groupValues[3].firstOrNull()?.let { sinoDigit[it] } ?: 0
        return tens + ones
    }

    private fun spokenNumbers(text: String): String = text
        .replace(gluedMeridiemRe) { it.value + " " } // "오후세시" → "오후 세시"
        .replace(spokenMonthDayRe) { m ->
            val month = sino(m.groupValues[1])
            val day = sino(m.groupValues[2])
            if (month == null || day == null || month !in 1..12 || day !in 1..31) m.value else "${month}월 ${day}일"
        }
        .replace(spokenMinuteAfterHourRe) { m -> sino(m.groupValues[1])?.let { "시 ${it}분" } ?: m.value }
        .replace(spokenRelMinuteRe) { m -> sino(m.groupValues[1])?.let { "${it}분" } ?: m.value }
        .replace(spokenRelDayRe) { m -> sino(m.groupValues[1])?.let { "$it${m.groupValues[2]}" } ?: m.value }
        .replace(spokenDayRe) { m -> sino(m.groupValues[1])?.takeIf { it in 1..31 }?.let { "${it}일" } ?: m.value }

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
            val month = m.groupValues[1].toInt()
            val day = m.groupValues[2].toInt()
            // 올해 없는 날짜(2월 29일)는 그 날짜가 있는 가장 가까운 해로. 2월 30일처럼 아예 없으면 날짜가 아니다.
            val d = (0..4).firstNotNullOfOrNull { safeDate(today.year + it, month, day) } ?: return null
            // 지난 지 두 달이 넘은 날짜는 내년 날짜로 본다. 최근에 지난 날짜는 지난 일의 기록.
            return DateHit(if (d.isBefore(today.minusDays(60))) d.plusYears(1) else d)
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
        relMonthWordRe.find(text)?.let { m ->
            return DateHit(today.plusMonths(korNum.getValue(m.groupValues[1]).toLong()))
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
            "오전" -> 9
            "오후" -> 14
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
