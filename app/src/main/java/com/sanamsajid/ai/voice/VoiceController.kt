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

    private val _finalUtterances = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val finalUtterances: SharedFlow<String> = _finalUtterances.asSharedFlow()

    private var isReleased: Boolean = false
    private var allowAutoRestartWhenNotFocused: Boolean = true
    private var activeMode: MicSessionMode = MicSessionMode.SINGLE_SHOT

    private val callerEngine: SanamCallerEngine by lazy {
        SanamCallerEngine(
            context = appContext,
            languageTag = languageTag,
            onFinalUtterance = { text ->
                if (isReleased) return@SanamCallerEngine
                val keepAuto = activeMode == MicSessionMode.AUTO_GUARDED && _uiState.value.isAutoRestartEnabled
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    isAutoRestartEnabled = keepAuto,
                    recognizedText = text,
                    latestFinalText = text,
                    errorMessage = null,
                    statusMessage = if (keepAuto) "Waiting patiently for next command..." else "Tap mic below to speak"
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

    val listenState: StateFlow<CallListenState>
        get() = callerEngine.listenState

    fun syncListenState(state: CallListenState) {
        if (isReleased) return
        when (state) {
            CallListenState.IDLE -> {
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    isPausedForSpeech = false,
                    statusMessage = if (_uiState.value.isAutoRestartEnabled) {
                        "Auto mode waiting..."
                    } else {
                        "Tap mic below to speak"
                    }
                )
            }
            CallListenState.LISTENING -> {
                _uiState.value = _uiState.value.copy(
                    isListening = true,
                    isPausedForSpeech = false,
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
            CallListenState.WAITING_PATIENTLY -> {
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    statusMessage = "Waiting patiently for your voice..."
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
            if (!isAvailable()) {
                _uiState.value = _uiState.value.copy(
                    isListening = false,
                    isAutoRestartEnabled = false,
                    errorMessage = "Speech recognition is not available on this device.",
                    statusMessage = "Voice service unavailable"
                )
                return
            }

            activeMode = MicSessionMode.AUTO_GUARDED
            _uiState.value = _uiState.value.copy(
                isAutoRestartEnabled = true,
                errorMessage = null,
                statusMessage = if (_uiState.value.isPausedForSpeech) {
                    "Sanam bol rahi hai..."
                } else {
                    "Sun rahi hoon, boliye..."
                }
            )
            callerEngine.startCallSession(
                muteBeep = muteBeep,
                mode = MicSessionMode.AUTO_GUARDED
            )
        } else {
            activeMode = MicSessionMode.SINGLE_SHOT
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
            statusMessage = when {
                paused -> "Sanam bol rahi hai..."
                _uiState.value.isAutoRestartEnabled -> "Waiting patiently for your voice..."
                else -> "Tap mic below to speak"
            }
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

        // ایک بار کلک کر کے کمانڈ دینے والا صاف سیشن (SINGLE_SHOT)
        activeMode = MicSessionMode.SINGLE_SHOT
        _uiState.value = _uiState.value.copy(
            isListening = true,
            isAutoRestartEnabled = false,
            errorMessage = null,
            statusMessage = "Sun rahi hoon, boliye..."
        )
        callerEngine.startCallSession(
            muteBeep = muteBeep,
            mode = MicSessionMode.SINGLE_SHOT
        )
    }

    fun stopListening(keepText: Boolean = true, disableAutoRestart: Boolean = true) {
        if (disableAutoRestart) {
            activeMode = MicSessionMode.SINGLE_SHOT
            callerEngine.stopCallSession()
        }
        _uiState.value = _uiState.value.copy(
            isListening = false,
            isAutoRestartEnabled = if (disableAutoRestart) false else _uiState.value.isAutoRestartEnabled,
            recognizedText = if (keepText) _uiState.value.recognizedText else "",
            statusMessage = if (!disableAutoRestart && _uiState.value.isAutoRestartEnabled) {
                "Waiting patiently for your voice..."
            } else {
                "Tap mic below to speak"
            }
        )
    }

    fun setStatusNote(text: String) {
        _uiState.value = _uiState.value.copy(statusMessage = text)
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        activeMode = MicSessionMode.SINGLE_SHOT
        callerEngine.release()
        _uiState.value = _uiState.value.copy(
            isListening = false,
            isAutoRestartEnabled = false,
            isPausedForSpeech = false,
            statusMessage = "Tap mic below to speak"
        )
    }
}
