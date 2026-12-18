package com.malmemo.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * 말을 글로 받아 적는다. 한 번 켜면 [stop] 을 부를 때까지 계속 듣는다.
 *
 * 안드로이드의 음성 인식기는 말이 잠깐 끊기면 스스로 듣기를 끝낸다. 그래서 한 토막이 끝날 때마다
 * (결과가 나왔든, 아무 말도 못 들었든) 곧바로 다시 듣기를 시작해 끊김 없이 이어 간다.
 *
 * 기기 안에서 동작하는(온디바이스) 음성 인식기를 우선 쓰고, 없으면 시스템 음성 인식기에 오프라인 인식을 요청한다.
 * 반드시 메인 스레드에서만 호출할 것.
 */
class SpeechInput(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var onDevice = false

    /** 켜져 있는 동안 true. 사용자가 끄거나 더 들을 수 없는 오류가 나면 false. */
    private var active = false

    /** 껐지만 마지막 토막의 결과를 기다리는 중. */
    private var draining = false
    private var lastPartial = ""
    private var listenStartedAt = 0L
    private var quickFailures = 0

    private var onPartial: (String) -> Unit = {}
    private var onSegment: (String) -> Unit = {}
    private var onStopped: (String) -> Unit = {}

    private val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        // 말 사이가 조금 떠도 한 토막으로 이어 듣도록 요청한다. (기기에 따라 무시될 수 있다)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
    }

    private val listenAgain = Runnable { listen() }
    private val giveUpDraining = Runnable { release() }

    /**
     * 듣기를 켠다.
     * @param onPartial 지금 말하고 있는 토막의 중간 결과 (계속 바뀐다)
     * @param onSegment 한 토막이 확정됐을 때
     * @param onStopped 더 들을 수 없어 스스로 꺼졌을 때, 이유. 사용자가 [stop] 으로 끈 경우에는 부르지 않는다.
     */
    fun start(onPartial: (String) -> Unit, onSegment: (String) -> Unit, onStopped: (String) -> Unit) {
        release()
        this.onPartial = onPartial
        this.onSegment = onSegment
        this.onStopped = onStopped
        active = true
        quickFailures = 0
        listen()
    }

    /** 듣기를 끈다. 말하던 토막이 있으면 그 결과까지는 받아 적는다. */
    fun stop() {
        if (!active) return
        active = false
        draining = true
        handler.removeCallbacks(listenAgain)
        runCatching { recognizer?.stopListening() }
        handler.postDelayed(giveUpDraining, 2500)
    }

    /** 듣기를 끄고, 아직 오지 않은 결과도 버린다. */
    fun cancel() = release()

    /** 켜 둔 채로 지금 듣던 토막만 버리고 새로 듣는다. (기록을 저장한 직후, 앞말이 다음 기록에 섞이지 않게) */
    fun startFresh() {
        if (!active) return
        lastPartial = ""
        runCatching { recognizer?.cancel() }
        handler.removeCallbacks(listenAgain)
        handler.postDelayed(listenAgain, RESTART_DELAY)
    }

    fun destroy() = release()

    private fun release() {
        active = false
        draining = false
        lastPartial = ""
        handler.removeCallbacks(listenAgain)
        handler.removeCallbacks(giveUpDraining)
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun listen() {
        if (!active) return
        val r = recognizer ?: create() ?: run {
            fail("이 기기에 음성 인식 기능이 없습니다. 키보드의 마이크 버튼을 써 보세요.")
            return
        }
        lastPartial = ""
        listenStartedAt = SystemClock.elapsedRealtime()
        runCatching { r.startListening(intent) }.onFailure { retryWithNewRecognizer() }
    }

    private fun create(): SpeechRecognizer? {
        onDevice = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        val r = when {
            onDevice -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> return null
        }
        r.setRecognitionListener(listener)
        recognizer = r
        return r
    }

    private fun fail(message: String) {
        release()
        onStopped(message)
    }

    /** 인식기가 꼬였을 때: 새로 만들어 다시 듣는다. 계속 안 되면 그만둔다. */
    private fun retryWithNewRecognizer() {
        quickFailures++
        if (quickFailures > MAX_QUICK_FAILURES) {
            fail("음성 인식을 이어 갈 수 없습니다. 잠시 뒤 마이크를 다시 눌러 주세요.")
            return
        }
        runCatching { recognizer?.destroy() }
        recognizer = null
        handler.removeCallbacks(listenAgain)
        handler.postDelayed(listenAgain, RESTART_DELAY * 3 * quickFailures)
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResults(partialResults: Bundle?) {
            if (!active && !draining) return
            best(partialResults)?.let {
                lastPartial = it
                onPartial(it)
            }
        }

        override fun onResults(results: Bundle?) {
            if (!active && !draining) return
            (best(results) ?: lastPartial.takeIf { it.isNotBlank() })?.let(onSegment)
            lastPartial = ""
            quickFailures = 0
            if (active) handler.postDelayed(listenAgain, RESTART_DELAY) else release()
        }

        override fun onError(error: Int) {
            if (!active && !draining) return
            // 중간 결과까지 들은 말은 잃지 않는다.
            if (lastPartial.isNotBlank()) onSegment(lastPartial)
            lastPartial = ""
            if (!active) {
                release()
                return
            }
            when (error) {
                // 말이 없었을 뿐이다. 계속 듣는다.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    val immediately = SystemClock.elapsedRealtime() - listenStartedAt < 500
                    if (immediately) {
                        // 켜자마자 바로 끝나기를 되풀이하는 기기에서 무한히 돌지 않게 한다.
                        retryWithNewRecognizer()
                    } else {
                        quickFailures = 0
                        handler.postDelayed(listenAgain, RESTART_DELAY)
                    }
                }
                // 인식기가 바쁘거나 연결이 끊겼다. 새로 만들어 다시 시도한다.
                SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                ERROR_TOO_MANY_REQUESTS, ERROR_SERVER_DISCONNECTED -> retryWithNewRecognizer()

                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
                ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> {
                    if (onDevice && Build.VERSION.SDK_INT >= 33) {
                        // 인터넷이 연결되어 있을 때 한국어 오프라인 팩 내려받기를 시스템에 요청한다.
                        runCatching { recognizer?.triggerModelDownload(intent) }
                    }
                    fail(
                        "오프라인 음성 인식에는 한국어 언어팩이 필요합니다. 인터넷이 될 때 한 번만 " +
                            "'설정 > Google > 음성 > 오프라인 음성 인식'에서 한국어를 내려받아 주세요."
                    )
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail("마이크 권한이 필요합니다.")
                SpeechRecognizer.ERROR_AUDIO -> fail("마이크를 쓸 수 없습니다. 다른 앱이 마이크를 쓰고 있는지 확인해 주세요.")
                else -> fail("음성 인식에 실패했습니다. (오류 $error)")
            }
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun best(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    private companion object {
        const val RESTART_DELAY = 120L
        const val MAX_QUICK_FAILURES = 5
        const val ERROR_TOO_MANY_REQUESTS = 10
        const val ERROR_SERVER_DISCONNECTED = 11
        const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
