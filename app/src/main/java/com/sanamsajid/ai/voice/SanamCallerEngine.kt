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

enum class CallListenState {
    IDLE,
    LISTENING,
    PROCESSING,
    PAUSED_FOR_SPEAKER,
    WAITING_PATIENTLY,
    ERROR_COOLDOWN
}

enum class MicSessionMode {
    SINGLE_SHOT,   // ایک بار کلک کر کے کمانڈ؛ جملہ آنے کے بعد پرسکون رک جائے
    AUTO_GUARDED   // اٹو موڈ؛ بار بار شور مچائے بغیر صبر سے انتظار کرے
}

/**
 * مائیک سیشن نگران (Supervisor):
 * طے کرتا ہے کہ مائیک کب کھلے، کب پاز رہے، اور کب غیر ضروری ری اسٹارٹ کے بغیر انتظار کرے۔
 */
private class MicSessionSupervisor {
    var sessionActive: Boolean = false
    var speakerBusy: Boolean = false
    var mode: MicSessionMode = MicSessionMode.SINGLE_SHOT
    var lastUtteranceText: String = ""
    var lastUtteranceTimeMs: Long = 0L

    fun canStartRecognizer(): Boolean = sessionActive && !speakerBusy

    fun shouldRestartAfterResult(hasText: Boolean): Boolean {
        if (!sessionActive || speakerBusy) return false
        return when (mode) {
            MicSessionMode.SINGLE_SHOT -> false
            MicSessionMode.AUTO_GUARDED -> true
        }
    }

    fun shouldRestartAfterError(errorCode: Int): Boolean {
        if (!sessionActive || speakerBusy) return false
        return when (mode) {
            MicSessionMode.SINGLE_SHOT -> false
            MicSessionMode.AUTO_GUARDED -> true
        }
    }

    fun isDuplicateUtterance(text: String, nowMs: Long): Boolean {
        val duplicate = text.equals(lastUtteranceText, ignoreCase = true) &&
            (nowMs - lastUtteranceTimeMs) < 1500L
        if (!duplicate) {
            lastUtteranceText = text
            lastUtteranceTimeMs = nowMs
        }
        return duplicate
    }

    fun resetSession() {
        sessionActive = false
        speakerBusy = false
    }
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
    private val supervisor = MicSessionSupervisor()

    private var speechRecognizer: SpeechRecognizer? = null
    private var muteBeepTemporarily = true
    private var savedNotificationVolume: Int? = null
    private var hasDispatchedCurrentSession = false

    private val _listenState = MutableStateFlow(CallListenState.IDLE)
    val listenState: StateFlow<CallListenState> = _listenState.asStateFlow()

    private val restartRunnable = Runnable {
        if (supervisor.canStartRecognizer()) {
            startRecognizerSession()
        } else if (supervisor.sessionActive && supervisor.speakerBusy) {
            _listenState.value = CallListenState.PAUSED_FOR_SPEAKER
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            restoreBeepVolumeIfNeeded()
            if (supervisor.canStartRecognizer()) {
                _listenState.value = CallListenState.LISTENING
            }
        }

        override fun onBeginningOfSpeech() {
            if (supervisor.canStartRecognizer()) {
                _listenState.value = CallListenState.LISTENING
            }
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (!supervisor.sessionActive) return
            _listenState.value = CallListenState.PROCESSING
        }

        override fun onError(error: Int) {
            restoreBeepVolumeIfNeeded()
            if (!supervisor.sessionActive) {
                _listenState.value = CallListenState.IDLE
                return
            }

            if (supervisor.speakerBusy) {
                _listenState.value = CallListenState.PAUSED_FOR_SPEAKER
                return
            }

            // اگر SINGLE_SHOT موڈ میں کمانڈ پہلے ہی جا چکی ہے تو مزید لوپ نہ چلے
            if (supervisor.mode == MicSessionMode.SINGLE_SHOT && hasDispatchedCurrentSession) {
                stopCallSession()
                return
            }

            if (!supervisor.shouldRestartAfterError(error)) {
                stopCallSession()
                return
            }

            // بار بار آن/آف سے بچنے کے لیے پرسکون انتظار/کول ڈاؤن
            val isSilentTimeout = error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

            _listenState.value = if (isSilentTimeout) {
                CallListenState.WAITING_PATIENTLY
            } else {
                CallListenState.ERROR_COOLDOWN
            }

            val delayMs = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 1400L
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1600L
                SpeechRecognizer.ERROR_CLIENT -> 1200L
                else -> 1300L
            }
            scheduleNextListen(delayMs)
        }

        override fun onResults(results: Bundle?) {
            restoreBeepVolumeIfNeeded()
            val text = extractBestText(results)
            var acceptedText = false

            if (text.isNotEmpty() && supervisor.sessionActive) {
                acceptedText = dispatchCleanUtterance(text)
            }

            if (!supervisor.sessionActive) {
                _listenState.value = CallListenState.IDLE
                return
            }

            if (supervisor.speakerBusy) {
                _listenState.value = CallListenState.PAUSED_FOR_SPEAKER
                return
            }

            if (supervisor.mode == MicSessionMode.SINGLE_SHOT && acceptedText) {
                // ایک کمانڈ مکمل ہونے پر سیشن سکون سے بند ہو جائے تاکہ بار بار کھلے نہیں
                mainHandler.postDelayed({
                    if (supervisor.mode == MicSessionMode.SINGLE_SHOT && !supervisor.speakerBusy) {
                        stopCallSession()
                    }
                }, 150L)
                return
            }

            if (supervisor.shouldRestartAfterResult(acceptedText)) {
                _listenState.value = CallListenState.WAITING_PATIENTLY
                val nextDelay = if (acceptedText) 1500L else 1200L
                scheduleNextListen(nextDelay)
            } else {
                stopCallSession()
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!supervisor.canStartRecognizer()) return
            val partial = extractBestText(partialResults)
            if (partial.isNotEmpty()) {
                onPartialUtterance?.invoke(partial)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    fun startCallSession(
        muteBeep: Boolean = true,
        mode: MicSessionMode = MicSessionMode.SINGLE_SHOT
    ) {
        muteBeepTemporarily = muteBeep
        supervisor.mode = mode
        supervisor.sessionActive = true
        hasDispatchedCurrentSession = false
        mainHandler.removeCallbacks(restartRunnable)

        if (supervisor.speakerBusy) {
            _listenState.value = CallListenState.PAUSED_FOR_SPEAKER
            return
        }

        startRecognizerSession()
    }

    fun stopCallSession() {
        mainHandler.removeCallbacks(restartRunnable)
        supervisor.resetSession()
        hasDispatchedCurrentSession = false
        destroyRecognizer()
        restoreBeepVolumeIfNeeded()
        _listenState.value = CallListenState.IDLE
    }

    fun setSpeakerSpeaking(speaking: Boolean) {
        supervisor.speakerBusy = speaking
        if (!supervisor.sessionActive) {
            if (!speaking && _listenState.value == CallListenState.PAUSED_FOR_SPEAKER) {
                _listenState.value = CallListenState.IDLE
            }
            return
        }

        if (speaking) {
            mainHandler.removeCallbacks(restartRunnable)
            destroyRecognizer()
            restoreBeepVolumeIfNeeded()
            _listenState.value = CallListenState.PAUSED_FOR_SPEAKER
        } else {
            // صنم کے بولنے کے بعد پرسکون وقفہ تاکہ اس کی اپنی آواز دوبارہ نہ سنی جائے
            if (supervisor.mode == MicSessionMode.SINGLE_SHOT && hasDispatchedCurrentSession) {
                stopCallSession()
                return
            }
            _listenState.value = CallListenState.WAITING_PATIENTLY
            scheduleNextListen(delayMs = 750L)
        }
    }

    private fun startRecognizerSession() {
        if (!supervisor.canStartRecognizer()) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) return

        mainHandler.post {
            if (!supervisor.canStartRecognizer()) return@post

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
                scheduleNextListen(delayMs = 1300L)
            }
        }
    }

    private fun scheduleNextListen(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (supervisor.canStartRecognizer()) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun extractBestText(bundle: Bundle?): String {
        val matches = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        return matches?.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
    }

    private fun dispatchCleanUtterance(text: String): Boolean {
        val now = System.currentTimeMillis()
        if (supervisor.isDuplicateUtterance(text, now)) {
            return false
        }
        hasDispatchedCurrentSession = true
        onFinalUtterance(text)
        return true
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
