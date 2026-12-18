package com.malmemo.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * 말을 글로 받아 적는다. 기기 안에서 동작하는(온디바이스) 음성 인식기를 우선 쓰고,
 * 없으면 시스템 음성 인식기에 오프라인 인식을 요청한다.
 * 반드시 메인 스레드에서만 호출할 것.
 */
class SpeechInput(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null

    private val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    }

    fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit, onError: (String) -> Unit) {
        destroy()
        val onDevice = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        val r = when {
            onDevice -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> {
                onError("이 기기에 음성 인식 기능이 없습니다. 키보드의 마이크 버튼을 써 보세요.")
                return
            }
        }
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partialResults: Bundle?) {
                best(partialResults)?.let(onPartial)
            }

            override fun onResults(results: Bundle?) {
                onFinal(best(results).orEmpty())
            }

            override fun onError(error: Int) {
                val needsLanguagePack = error == SpeechRecognizer.ERROR_NETWORK ||
                    error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_SERVER ||
                    error == 12 || error == 13 // ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE
                if (needsLanguagePack && onDevice && Build.VERSION.SDK_INT >= 33) {
                    // 인터넷이 연결되어 있을 때 한국어 오프라인 팩 내려받기를 시스템에 요청한다.
                    runCatching { r.triggerModelDownload(intent) }
                }
                onError(
                    when {
                        needsLanguagePack ->
                            "오프라인 음성 인식에는 한국어 언어팩이 필요합니다. 인터넷이 될 때 한 번만 " +
                                "'설정 > Google > 음성 > 오프라인 음성 인식'에서 한국어를 내려받아 주세요."
                        error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "말소리를 듣지 못했어요. 다시 눌러 말해 주세요."
                        error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요합니다."
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "음성 인식기가 사용 중입니다. 잠시 뒤 다시 해 주세요."
                        else -> "음성 인식에 실패했습니다. (오류 $error)"
                    }
                )
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        r.startListening(intent)
    }

    /** 듣기를 끝내고 지금까지 들은 말로 결과를 낸다. */
    fun stop() {
        recognizer?.stopListening()
    }

    fun destroy() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun best(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
}
