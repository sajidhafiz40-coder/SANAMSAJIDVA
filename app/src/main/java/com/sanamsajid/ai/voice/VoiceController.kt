package com.sanamsajid.ai.voice

import android.content.Context
import android.content.Intent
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

data class VoiceUiState(
    val isListening: Boolean = false,
    val isAutoRestartEnabled: Boolean = false,
    val isPausedForSpeech: Boolean = false,
    val recognizedText: String = "",
    val statusMessage: String = "Tap mic below to speak",
    val errorMessage: String? = null
)

class VoiceController(private val context: Context) {

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var activeLanguageTag: String = "ur-PK"
    private var manualStopRequested: Boolean = false
    private var isReleased: Boolean = false

    private val restartRunnable = Runnable {
        if (!isReleased &&
            !manualStopRequested &&
            _uiState.value.isAutoRestartEnabled &&
            !_uiState.value.isPausedForSpeech &&
            !_uiState.value.isListening
        ) {
            startListeningInternal(activeLanguageTag)
        }
    }

    fun isAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context)
    }

    fun setAutoRestart(enabled: Boolean) {
        manualStopRequested = !enabled
        if (!enabled) {
            mainHandler.removeCallbacks(restartRunnable)
        }
        _uiState.value = _uiState.value.copy(
            isAutoRestartEnabled = enabled,
            statusMessage = if (enabled) "Auto-listen active" else "Tap mic below to speak"
        )
        if (enabled && !_uiState.value.isPausedForSpeech && !_uiState.value.isListening && !isReleased) {
            scheduleRestart(250L)
        }
    }

    fun setPausedForSpeech(paused: Boolean) {
        _uiState.value = _uiState.value.copy(isPausedForSpeech = paused)
        if (paused) {
            mainHandler.removeCallbacks(restartRunnable)
            if (_uiState.value.isListening) {
                destroyRecognizerOnly()
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    statusMessage = "Sanam bol rahi hai..."
                )
            }
        } else if (!isReleased && !manualStopRequested && _uiState.value.isAutoRestartEnabled) {
            scheduleRestart(450L)
        }
    }

    fun startListening(languageTag: String = "ur-PK") {
        if (isReleased) return
        activeLanguageTag = languageTag
        manualStopRequested = false
        mainHandler.removeCallbacks(restartRunnable)

        if (!isAvailable()) {
            _uiState.value = _uiState.value.copy(
                isListening = false,
                errorMessage = "Speech recognition is not available on this device.",
                statusMessage = "Voice service unavailable"
            )
            return
        }

        startListeningInternal(languageTag)
    }

    private fun startListeningInternal(languageTag: String) {
        if (isReleased || _uiState.value.isPausedForSpeech) return

        destroyRecognizerOnly()

        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _uiState.value = _uiState.value.copy(
                    isListening = true,
                    errorMessage = null,
                    statusMessage = "Sun rahi hoon, boliye..."
                )
            }

            override fun onBeginningOfSpeech() {
                _uiState.value = _uiState.value.copy(
                    isListening = true,
                    statusMessage = "Voice detected..."
                )
            }

            override fun onRmsChanged(rmsdB: Float) = Unit

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    statusMessage = "Processing voice..."
                )
            }

            override fun onError(error: Int) {
                val message = mapSpeechError(error)
                val shouldAutoRetry = !manualStopRequested &&
                    !isReleased &&
                    _uiState.value.isAutoRestartEnabled &&
                    !_uiState.value.isPausedForSpeech &&
                    error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS &&
                    error != SpeechRecognizer.ERROR_CLIENT

                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    errorMessage = message,
                    statusMessage = if (shouldAutoRetry) "Dobara sunne ki tayari..." else "Tap mic below to speak"
                )

                if (shouldAutoRetry) {
                    val delay = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                        SpeechRecognizer.ERROR_SERVER -> 1100L
                        else -> 650L
                    }
                    scheduleRestart(delay)
                }
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val bestMatch = matches?.firstOrNull()?.trim().orEmpty()
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    recognizedText = bestMatch,
                    errorMessage = null,
                    statusMessage = if (bestMatch.isNotEmpty()) "Heard: $bestMatch" else "Tap mic below to speak"
                )
                if (!manualStopRequested &&
                    !isReleased &&
                    _uiState.value.isAutoRestartEnabled &&
                    !_uiState.value.isPausedForSpeech
                ) {
                    scheduleRestart(700L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotEmpty()) {
                    _uiState.value = _uiState.value.copy(
                        recognizedText = partial
                    )
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val locale = Locale.forLanguageTag(languageTag)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }

        speechRecognizer = recognizer
        _uiState.value = _uiState.value.copy(
            isListening = true,
            errorMessage = null,
            statusMessage = "Starting microphone..."
        )
        try {
            recognizer.startListening(intent)
        } catch (e: Exception) {
            destroyRecognizerOnly()
            _uiState.value = _uiState.value.copy(
                isListening = false,
                errorMessage = "Microphone start nahi ho saka.",
                statusMessage = "Tap mic below to speak"
            )
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun destroyRecognizerOnly() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        } finally {
            speechRecognizer = null
        }
    }

    fun stopListening(keepText: Boolean = true, disableAutoRestart: Boolean = true) {
        if (disableAutoRestart) {
            manualStopRequested = true
            mainHandler.removeCallbacks(restartRunnable)
        }
        destroyRecognizerOnly()
        _uiState.value = _uiState.value.copy(
            isListening = false,
            isAutoRestartEnabled = if (disableAutoRestart) false else _uiState.value.isAutoRestartEnabled,
            recognizedText = if (keepText) _uiState.value.recognizedText else "",
            statusMessage = "Tap mic below to speak"
        )
    }

    fun setStatusNote(text: String) {
        _uiState.value = _uiState.value.copy(statusMessage = text)
    }

    private fun mapSpeechError(error: Int): String {
        return when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error occurred."
            SpeechRecognizer.ERROR_CLIENT -> "Voice input cancelled."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network issue during speech recognition."
            SpeechRecognizer.ERROR_NO_MATCH -> "Awaaz wazeh nahi aayi, dobara bolein."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service is busy, try again."
            SpeechRecognizer.ERROR_SERVER -> "Speech server error."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Koi awaaz nahi suni gayi."
            else -> "Could not recognize speech."
        }
    }

    fun release() {
        isReleased = true
        manualStopRequested = true
        mainHandler.removeCallbacks(restartRunnable)
        destroyRecognizerOnly()
    }
}
