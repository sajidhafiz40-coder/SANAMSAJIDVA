package com.sanamsajid.ai.voice

import android.content.Context
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class VoiceUiState(
    val isListening: Boolean = false,
    val isAutoRestartEnabled: Boolean = false,
    val isPausedForSpeech: Boolean = false,
    val recognizedText: String = "",
    val latestFinalText: String = "",
    val statusMessage: String = "Tap mic below to speak",
    val errorMessage: String? = null
)

class VoiceController(
    private val context: Context,
    private val languageTag: String = "ur-PK"
) {
    private val appContext = context.applicationContext

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    // ایکشن کمانڈ سسٹم یا صنم انجن کے لیے فائنل جملے کا صاف بہاؤ
    private val _finalUtterances = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val finalUtterances: SharedFlow<String> = _finalUtterances.asSharedFlow()

    private var isReleased: Boolean = false
    private var allowAutoRestartWhenNotFocused: Boolean = true

    private val callerEngine: SanamCallerEngine by lazy {
        SanamCallerEngine(
            context = appContext,
            languageTag = languageTag,
            onFinalUtterance = { text ->
                if (isReleased) return@SanamCallerEngine
                _uiState.value = _uiState.value.copy(
                    recognizedText = text,
                    latestFinalText = text,
                    errorMessage = null,
                    statusMessage = "Heard: $text"
                )
                _finalUtterances.tryEmit(text)
            },
            onPartialUtterance = { partial ->
                if (isReleased || _uiState.value.isPausedForSpeech) return@SanamCallerEngine
                _uiState.value = _uiState.value.copy(
                    recognizedText = partial
                )
            }
        )
    }

    init {
        // کالر انجن کی CallListenState کو VoiceUiState کے ساتھ ہم آہنگ رکھنا
        // اگر آپ CoroutineScope باہر سے دیں تو وہاں collect کر سکتے ہیں، یا helper methods سے سنک رکھیں
    }

    fun syncListenState(state: CallListenState) {
        if (isReleased) return
        when (state) {
            CallListenState.IDLE -> {
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    statusMessage = if (_uiState.value.isAutoRestartEnabled) "Call standby..." else "Tap mic below to speak"
                )
            }
            CallListenState.LISTENING -> {
                _uiState.value = _uiState.value.copy(
                    isListening = true,
                    errorMessage = null,
                    statusMessage = "Sun rahi hoon, boliye..."
                )
            }
            CallListenState.PROCESSING -> {
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    statusMessage = "Processing voice..."
                )
            }
            CallListenState.PAUSED_FOR_SPEAKER -> {
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    isPausedForSpeech = true,
                    statusMessage = "Sanam bol rahi hai..."
                )
            }
            CallListenState.ERROR_COOLDOWN -> {
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    statusMessage = "Calm caller cooldown..."
                )
            }
        }
    }

    fun isAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(appContext)
    }

    fun setAutoRestart(enabled: Boolean, muteBeep: Boolean = true) {
        if (isReleased) return

        if (enabled) {
            _uiState.value = _uiState.value.copy(
                isAutoRestartEnabled = true,
                errorMessage = null,
                statusMessage = "Caller live mode active"
            )
            if (!_uiState.value.isPausedForSpeech) {
                callerEngine.startCallSession(muteBeep = muteBeep)
                _uiState.value = _uiState.value.copy(isListening = true)
            }
        } else {
            _uiState.value = _uiState.value.copy(
                isAutoRestartEnabled = false,
                isListening = false,
                statusMessage = "Tap mic below to speak"
            )
            callerEngine.stopCallSession()
        }
    }

    fun setBackgroundAutoRestartAllowed(allowed: Boolean) {
        allowAutoRestartWhenNotFocused = allowed
    }

    fun isBackgroundAutoRestartAllowed(): Boolean = allowAutoRestartWhenNotFocused

    fun setPausedForSpeech(paused: Boolean) {
        if (isReleased) return
        _uiState.value = _uiState.value.copy(
            isPausedForSpeech = paused,
            isListening = if (paused) false else _uiState.value.isListening,
            statusMessage = if (paused) "Sanam bol rahi hai..." else "Sun rahi hoon, boliye..."
        )
        callerEngine.setSpeakerSpeaking(paused)
    }

    fun startListening(languageTag: String = this.languageTag, muteBeep: Boolean = true) {
        if (isReleased) return

        if (!isAvailable()) {
            _uiState.value = _uiState.value.copy(
                isListening = false,
                errorMessage = "Speech recognition is not available on this device.",
                statusMessage = "Voice service unavailable"
            )
            return
        }

        _uiState.value = _uiState.value.copy(
            isAutoRestartEnabled = true,
            errorMessage = null,
            statusMessage = "Sun rahi hoon, boliye..."
        )
        callerEngine.startCallSession(muteBeep = muteBeep)
    }

    fun stopListening(keepText: Boolean = true, disableAutoRestart: Boolean = true) {
        if (disableAutoRestart) {
            callerEngine.stopCallSession()
        }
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

    fun release() {
        if (isReleased) return
        isReleased = true
        callerEngine.release()
        _uiState.value = _uiState.value.copy(
            isListening = false,
            isAutoRestartEnabled = false,
            statusMessage = "Tap mic below to speak"
        )
    }
}
