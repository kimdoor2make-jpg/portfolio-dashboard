package com.malmemo.core

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AnalyzerTest {
    // 2026-12-18 은 금요일
    private val now = LocalDateTime.of(2026, 12, 18, 10, 0)

    private fun timed(text: String, expected: LocalDateTime, at: LocalDateTime = now) =
        assertEquals(ParsedSchedule(expected, false), ScheduleParser.parse(text, at), text)

    private fun allDay(text: String, y: Int, m: Int, d: Int) =
        assertEquals(ParsedSchedule(LocalDateTime.of(y, m, d, 0, 0), true), ScheduleParser.parse(text, now), text)

    private fun none(text: String) = assertNull(ScheduleParser.parse(text, now), text)

    private fun category(text: String, expected: Category) =
        assertEquals(expected, Classifier.classify(text, ScheduleParser.parse(text, now) != null), text)

    @Test fun dayWordsWithTime() {
        timed("내일 오후 3시에 치과 예약", LocalDateTime.of(2026, 12, 19, 15, 0))
        timed("모레 저녁에 회식", LocalDateTime.of(2026, 12, 20, 19, 0))
        timed("내일모레 아침 7시 반 조깅", LocalDateTime.of(2026, 12, 20, 7, 30))
        timed("낼 10시 은행", LocalDateTime.of(2026, 12, 19, 10, 0))
        timed("오늘 밤 12시 마감", LocalDateTime.of(2026, 12, 19, 0, 0))
    }

    @Test fun weekdays() {
        timed("다음 주 화요일 10시 회의", LocalDateTime.of(2026, 12, 22, 10, 0))
        timed("담주 수욜 2시 미팅", LocalDateTime.of(2026, 12, 23, 14, 0))
        timed("금요일 7시 저녁 약속", LocalDateTime.of(2026, 12, 18, 19, 0))
        timed("금요일 9시 회의", LocalDateTime.of(2026, 12, 25, 9, 0)) // 오늘(금) 9시는 이미 지남 → 다음 주
        allDay("일요일에 대청소", 2026, 12, 20)
        allDay("이번 주말 캠핑", 2026, 12, 19)
        allDay("다음 주에 건강검진 받기", 2026, 12, 21)
    }

    @Test fun explicitDates() {
        allDay("12월 25일 가족 모임", 2026, 12, 25)
        allDay("카드값 35만원 25일까지 납부", 2026, 12, 25)
        allDay("3월 5일 뒤풀이", 2027, 3, 5)
        allDay("5일에 월세 이체", 2027, 1, 5)
        allDay("다음 달 3일 이사", 2027, 1, 3)
        allDay("12/31 송년회", 2026, 12, 31)
        timed("1월 5일 오전 9시 30분 건강검진", LocalDateTime.of(2027, 1, 5, 9, 30))
        timed("2027년 2월 1일 14시 면접", LocalDateTime.of(2027, 2, 1, 14, 0))
        allDay("3일 뒤 택배 도착", 2026, 12, 21)
        allDay("이틀 뒤 반납", 2026, 12, 20)
    }

    @Test fun timeOnly() {
        timed("3시에 엄마한테 전화", LocalDateTime.of(2026, 12, 18, 15, 0))
        timed("9시에 약 먹기", LocalDateTime.of(2026, 12, 18, 21, 0))
        timed("15:30 미팅", LocalDateTime.of(2026, 12, 18, 15, 30))
        timed("세 시 반에 간식", LocalDateTime.of(2026, 12, 18, 15, 30))
        timed("오전 8시 출근", LocalDateTime.of(2026, 12, 19, 8, 0))
        timed("3시에 전화", LocalDateTime.of(2026, 12, 19, 15, 0), at = LocalDateTime.of(2026, 12, 18, 16, 0))
    }

    @Test fun relative() {
        timed("30분 뒤에 빨래 꺼내기", LocalDateTime.of(2026, 12, 18, 10, 30))
        timed("2시간 후 약 먹기", LocalDateTime.of(2026, 12, 18, 12, 0))
        timed("한 시간 반 뒤에 출발", LocalDateTime.of(2026, 12, 18, 11, 30))
    }

    private fun repeating(text: String, expected: LocalDateTime, allDay: Boolean, repeat: Repeat) =
        assertEquals(ParsedSchedule(expected, allDay, repeat), ScheduleParser.parse(text, now), text)

    @Test fun repeatingSchedules() {
        // 지금은 2026-12-18 금요일 10:00
        repeating("매주 월요일 10시 주간 회의", LocalDateTime.of(2026, 12, 21, 10, 0), false, Repeat.WEEKLY)
        repeating("금요일마다 9시 청소", LocalDateTime.of(2026, 12, 25, 9, 0), false, Repeat.WEEKLY)
        repeating("매주 금요일 저녁 7시 모임", LocalDateTime.of(2026, 12, 18, 19, 0), false, Repeat.WEEKLY)
        repeating("매주 일요일 대청소", LocalDateTime.of(2026, 12, 20, 0, 0), true, Repeat.WEEKLY)
        repeating("매일 아침 8시 약 먹기", LocalDateTime.of(2026, 12, 19, 8, 0), false, Repeat.DAILY)
        repeating("매일 9시 영양제", LocalDateTime.of(2026, 12, 19, 9, 0), false, Repeat.DAILY)
        repeating("매일 저녁 산책", LocalDateTime.of(2026, 12, 18, 19, 0), false, Repeat.DAILY)
        repeating("매일 물 2리터 마시기", LocalDateTime.of(2026, 12, 18, 0, 0), true, Repeat.DAILY)
        repeating("평일마다 오후 6시 운동", LocalDateTime.of(2026, 12, 18, 18, 0), false, Repeat.WEEKDAYS)
        repeating("평일마다 오전 7시 기상", LocalDateTime.of(2026, 12, 21, 7, 0), false, Repeat.WEEKDAYS)
        repeating("매달 25일 월세 이체", LocalDateTime.of(2026, 12, 25, 0, 0), true, Repeat.MONTHLY)
        repeating("매월 5일 오전 10시 관리비 납부", LocalDateTime.of(2027, 1, 5, 10, 0), false, Repeat.MONTHLY)
        repeating("매년 3월 5일 결혼기념일", LocalDateTime.of(2027, 3, 5, 0, 0), true, Repeat.YEARLY)
        repeating("매년 12월 10일 건강검진", LocalDateTime.of(2027, 12, 10, 0, 0), true, Repeat.YEARLY)
        none("매주 바쁘다")
        none("매일 운동했다")
        none("매달 돈이 모자라")
    }

    @Test fun nextOccurrence() {
        val anchor = LocalDateTime.of(2026, 12, 21, 10, 0) // 월요일
        fun next(repeat: Repeat, after: LocalDateTime) = Recurrence.next(anchor, repeat, after)
        assertEquals(anchor, next(Repeat.WEEKLY, now))
        assertEquals(LocalDateTime.of(2026, 12, 28, 10, 0), next(Repeat.WEEKLY, anchor))
        assertEquals(LocalDateTime.of(2027, 3, 1, 10, 0), next(Repeat.WEEKLY, LocalDateTime.of(2027, 2, 22, 10, 0)))
        assertEquals(LocalDateTime.of(2026, 12, 28, 10, 0), next(Repeat.WEEKDAYS, LocalDateTime.of(2026, 12, 25, 10, 0)))
        assertEquals(LocalDateTime.of(2027, 1, 21, 10, 0), next(Repeat.MONTHLY, anchor))
        assertEquals(LocalDateTime.of(2027, 12, 21, 10, 0), next(Repeat.YEARLY, anchor))
        assertEquals(LocalDateTime.of(2026, 12, 22, 10, 0), next(Repeat.DAILY, anchor))
        assertNull(next(Repeat.NONE, anchor))
        // 31일 반복은 짧은 달에서 말일로 당겨지고, 다음 달엔 다시 31일.
        val end = LocalDateTime.of(2027, 1, 31, 9, 0)
        assertEquals(LocalDateTime.of(2027, 2, 28, 9, 0), Recurrence.next(end, Repeat.MONTHLY, end))
        assertEquals(LocalDateTime.of(2027, 3, 31, 9, 0), Recurrence.next(end, Repeat.MONTHLY, LocalDateTime.of(2027, 2, 28, 9, 0)))
    }

    @Test fun notSchedules() {
        none("어제 3시에 회의했다")
        none("3시에 점심 먹었다")
        none("우유랑 계란 사야 함")
        none("3시간 동안 공부했다")
        none("오늘 날씨 좋다")
        none("12월 10일 회의 내용 정리")
        none("이번 주는 바쁘다")
        none("다음 주문은 다른 곳에서")
        none("2일 동안 여행")
    }

    @Test fun categories() {
        category("내일 오후 3시에 치과 예약", Category.HEALTH)
        category("다음 주 화요일 10시 회의", Category.WORK)
        category("우유랑 계란 사야 함", Category.SHOPPING)
        category("카드값 35만원 25일까지 납부", Category.MONEY)
        category("30분 뒤에 빨래 꺼내기", Category.TODO)
        category("12월 25일 가족 모임", Category.APPOINTMENT)
        category("영어 단어 시험 범위 확인", Category.STUDY)
        category("앱 아이디어: 말로 쓰는 가계부", Category.IDEA)
        category("모레 5시", Category.APPOINTMENT)
        category("하늘이 참 맑다", Category.NOTE)
    }
}
