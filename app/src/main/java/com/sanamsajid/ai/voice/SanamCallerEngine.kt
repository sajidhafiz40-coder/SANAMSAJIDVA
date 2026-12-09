package com.sanamsajid.ai.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class CallListenState {
    IDLE,
    LISTENING,
    PROCESSING,
    PAUSED_FOR_SPEAKER,
    ERROR_COOLDOWN
}

class SanamCallerEngine(
    context: Context,
    private val languageTag: String = "ur-PK",
    private val onFinalUtterance: (String) -> Unit,
    private val onPartialUtterance: ((String) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var speechRecognizer: SpeechRecognizer? = null
    private var isCallActive = false
    private var isSpeakerBusy = false
    private var muteBeepTemporarily = true
    private var savedNotificationVolume: Int? = null
    private var lastDispatchedText: String = ""
    private var lastDispatchTimeMs: Long = 0L

    private val _listenState = MutableStateFlow(CallListenState.IDLE)
    val listenState: StateFlow<CallListenState> = _listenState.asStateFlow()

    private val restartRunnable = Runnable {
        if (isCallActive && !isSpeakerBusy) {
            startRecognizerSession()
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            restoreBeepVolumeIfNeeded()
            if (isCallActive && !isSpeakerBusy) {
                _listenState.value = CallListenState.LISTENING
            }
        }

        override fun onBeginningOfSpeech() {
            if (isCallActive && !isSpeakerBusy) {
                _listenState.value = CallListenState.LISTENING
            }
        }

        override fun onRmsChanged(rmsdB: Float) {
            // آواز کی سطح کے لیے؛ کوئی بیپ یا اسٹیٹ فلپ نہیں
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (!isCallActive) return
            _listenState.value = CallListenState.PROCESSING
            scheduleNextListen(delayMs = 250L)
        }

        override fun onError(error: Int) {
            restoreBeepVolumeIfNeeded()
            if (!isCallActive) {
                _listenState.value = CallListenState.IDLE
                return
            }

            if (isSpeakerBusy) {
                _listenState.value = CallListenState.PAUSED_FOR_SPEAKER
                return
            }

            // بار بار آن/آف لوپ روکنے کے لیے ہموار کول ڈاؤن
            _listenState.value = CallListenState.ERROR_COOLDOWN
            val cooldownMs = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 350L
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 800L
                else -> 600L
            }
            scheduleNextListen(delayMs = cooldownMs)
        }

        override fun onResults(results: Bundle?) {
            restoreBeepVolumeIfNeeded()
            val text = extractBestText(results)
            if (text.isNotEmpty()) {
                dispatchCleanUtterance(text)
            }

            if (isCallActive && !isSpeakerBusy) {
                scheduleNextListen(delayMs = 200L)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isCallActive || isSpeakerBusy) return
            val partial = extractBestText(partialResults)
            if (partial.isNotEmpty()) {
                onPartialUtterance?.invoke(partial)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    fun startCallSession(muteBeep: Boolean = true) {
        muteBeepTemporarily = muteBeep
        isCallActive = true
        mainHandler.removeCallbacks(restartRunnable)

        if (isSpeakerBusy) {
            _listenState.value = CallListenState.PAUSED_FOR_SPEAKER
            return
        }

        startRecognizerSession()
    }

    fun stopCallSession() {
        isCallActive = false
        mainHandler.removeCallbacks(restartRunnable)
        destroyRecognizer()
        restoreBeepVolumeIfNeeded()
        _listenState.value = CallListenState.IDLE
    }

    fun setSpeakerSpeaking(speaking: Boolean) {
        isSpeakerBusy = speaking
        if (!isCallActive) return

        if (speaking) {
            mainHandler.removeCallbacks(restartRunnable)
            destroyRecognizer()
            restoreBeepVolumeIfNeeded()
            _listenState.value = CallListenState.PAUSED_FOR_SPEAKER
        } else {
            _listenState.value = CallListenState.PROCESSING
            scheduleNextListen(delayMs = 250L)
        }
    }

    private fun startRecognizerSession() {
        if (!isCallActive || isSpeakerBusy) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) return

        mainHandler.post {
            if (!isCallActive || isSpeakerBusy) return@post

            destroyRecognizer()
            muteBeepIfNeeded()

            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                setRecognitionListener(recognitionListener)
            }
            speechRecognizer = recognizer

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }

            try {
                _listenState.value = CallListenState.PROCESSING
                recognizer.startListening(intent)
            } catch (_: Exception) {
                restoreBeepVolumeIfNeeded()
                scheduleNextListen(delayMs = 600L)
            }
        }
    }

    private fun scheduleNextListen(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (isCallActive && !isSpeakerBusy) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun extractBestText(bundle: Bundle?): String {
        val matches = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        return matches?.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
    }

    private fun dispatchCleanUtterance(text: String) {
        val now = System.currentTimeMillis()
        // ایک ہی جملے کے فوری ڈپلیکیٹ ٹرگر کو روکنے کے لیے مختصر گارڈ
        if (text.equals(lastDispatchedText, ignoreCase = true) && (now - lastDispatchTimeMs) < 1200L) {
            return
        }
        lastDispatchedText = text
        lastDispatchTimeMs = now
        onFinalUtterance(text)
    }

    private fun muteBeepIfNeeded() {
        if (!muteBeepTemporarily) return
        try {
            if (savedNotificationVolume == null) {
                savedNotificationVolume = audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
                audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)
            }
        } catch (_: Exception) {
        }
    }

    private fun restoreBeepVolumeIfNeeded() {
        val previous = savedNotificationVolume ?: return
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, previous, 0)
        } catch (_: Exception) {
        } finally {
            savedNotificationVolume = null
        }
    }

    private fun destroyRecognizer() {
        speechRecognizer?.let { recognizer ->
            try {
                recognizer.stopListening()
                recognizer.cancel()
                recognizer.destroy()
            } catch (_: Exception) {
            }
        }
        speechRecognizer = null
    }

    fun release() {
        stopCallSession()
    }
}
