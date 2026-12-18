package com.malmemo.app

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.Duration

/** 마이크가 "끌 때까지 켜져 있는지" 가짜 음성 인식기로 확인한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpeechInputTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val partials = ArrayList<String>()
    private val segments = ArrayList<String>()
    private var stopped: String? = null

    private fun results(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    private fun recognizer() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    private fun idle(ms: Long = 200) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun start(): SpeechInput {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        return SpeechInput(app).apply {
            start(onPartial = { partials += it }, onSegment = { segments += it }, onStopped = { stopped = it })
        }.also { idle() }
    }

    @Test
    fun keepsListeningAcrossPausesUntilStopped() {
        val speech = start()
        val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()

        // 첫 토막
        recognizer().triggerOnPartialResults(results("내일 오후"))
        recognizer().triggerOnResults(results("내일 오후 3시에 치과"))
        idle()
        // 말이 없어 인식기가 스스로 끝내도(오류 7, 6) 계속 듣는다
        idle(1000)
        recognizer().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        idle(1000)
        recognizer().triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        idle()
        // 둘째 토막
        recognizer().triggerOnResults(results("예약"))
        idle()

        assertEquals(listOf("내일 오후"), partials)
        assertEquals(listOf("내일 오후 3시에 치과", "예약"), segments)
        assertNull("스스로 꺼지면 안 된다", stopped)
        assertTrue("같은 인식기로 계속 듣는다", first === ShadowSpeechRecognizer.getLatestSpeechRecognizer())

        // 중간 결과만 나오고 끊긴 말도 잃지 않는다
        recognizer().triggerOnPartialResults(results("꼭 가기"))
        idle(1000)
        recognizer().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals("꼭 가기", segments.last())

        // 끄면: 말하던 토막의 결과까지만 받고, 그 뒤로는 아무것도 받지 않는다
        idle()
        speech.stop()
        recognizer().triggerOnResults(results("마지막 말"))
        idle(3000)
        assertEquals("마지막 말", segments.last())
        val count = segments.size
        recognizer().triggerOnResults(results("꺼진 뒤의 말"))
        assertEquals(count, segments.size)
        assertNull(stopped)
    }

    @Test
    fun recoversFromBusyRecognizerAndReportsFatalErrors() {
        start()
        val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()

        // 인식기가 바쁘다고 하면 새로 만들어 이어 간다
        recognizer().triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        idle(1000)
        assertNull(stopped)
        assertTrue(first !== ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        recognizer().triggerOnResults(results("이어서 말함"))
        assertEquals(listOf("이어서 말함"), segments)

        // 더 들을 수 없는 오류면 이유를 알리고 꺼진다
        idle()
        recognizer().triggerOnError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        assertEquals("마이크 권한이 필요합니다.", stopped)
    }

    @Test
    fun startFreshDropsTheUtteranceInProgress() {
        val speech = start()
        recognizer().triggerOnPartialResults(results("방금 저장한 말의 뒷부분"))
        speech.startFresh() // 기록을 저장한 직후
        idle()
        recognizer().triggerOnResults(results("다음 기록"))
        assertEquals(listOf("다음 기록"), segments)
    }
}
