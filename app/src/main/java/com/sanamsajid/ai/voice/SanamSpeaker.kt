package com.sanamsajid.ai.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

class SanamSpeaker(context: Context) {

    private val appContext = context.applicationContext
    private var isReady = false

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            isReady = true
            applyLocale("en-US")
        }
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _isSpeaking.value = true
            }

            override fun onDone(utteranceId: String?) {
                _isSpeaking.value = false
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _isSpeaking.value = false
            }
        })
    }

    private fun applyLocale(preferredTag: String): Boolean {
        val candidates = listOf(
            Locale.forLanguageTag(preferredTag),
            Locale.forLanguageTag("hi-IN"),
            Locale.US,
            Locale.getDefault()
        )
        for (locale in candidates) {
            val result = tts.isLanguageAvailable(locale)
            if (result == TextToSpeech.LANG_AVAILABLE ||
                result == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                result == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
            ) {
                tts.language = locale
                return true
            }
        }
        return false
    }

    fun speak(text: String, preferredTag: String = "en-US") {
        val cleanText = text.trim()
        if (cleanText.isEmpty() || !isReady) return

        applyLocale(preferredTag)
        val utteranceId = UUID.randomUUID().toString()
        tts.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stop() {
        if (isReady) {
            tts.stop()
        }
        _isSpeaking.value = false
    }

    fun release() {
        stop()
        tts.shutdown()
    }
}
