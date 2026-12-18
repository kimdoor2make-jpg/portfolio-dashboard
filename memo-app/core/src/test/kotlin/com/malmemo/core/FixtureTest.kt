package com.malmemo.core

import java.io.File
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 휴대폰 앱(Kotlin)과 컴퓨터 앱(JavaScript)이 문장을 똑같이 해석하는지 지키는 기준표.
 *
 * fixtures/corpus.txt 의 문장들을 여러 시점에서 분석한 결과가 fixtures/expected.tsv 와 같아야 한다.
 * 컴퓨터 앱의 테스트(desktop/test.js)도 같은 expected.tsv 를 기준으로 삼는다.
 * 분석 규칙을 일부러 바꿨다면 -DupdateFixtures=true 로 기준표를 다시 만들고 컴퓨터 앱도 맞춰 고칠 것.
 */
class FixtureTest {
    private val nows = listOf(
        LocalDateTime.of(2026, 12, 18, 10, 0),  // 금요일 오전
        LocalDateTime.of(2026, 12, 18, 16, 0),  // 금요일 오후
        LocalDateTime.of(2027, 1, 31, 23, 30),  // 일요일, 월말 밤
        LocalDateTime.of(2027, 2, 27, 8, 15),   // 토요일
        LocalDateTime.of(2028, 2, 29, 12, 0),   // 윤년 2월 29일
    )

    @Test fun matchesSharedFixtures() {
        val corpus = File("../fixtures/corpus.txt").readLines().filter { it.isNotBlank() }
        val actual = buildString {
            for (now in nows) for (sentence in corpus) {
                val schedule = ScheduleParser.parse(sentence, now)
                val category = Classifier.classify(sentence, schedule != null)
                append(
                    listOf(
                        now, sentence, category.name, schedule?.dateTime ?: "-",
                        schedule?.allDay ?: false, schedule?.repeat ?: Repeat.NONE,
                    ).joinToString("\t")
                ).append('\n')
            }
        }
        val expected = File("../fixtures/expected.tsv")
        if (System.getProperty("updateFixtures") == "true" || !expected.exists()) expected.writeText(actual)
        assertEquals(expected.readText(), actual)
    }
}
