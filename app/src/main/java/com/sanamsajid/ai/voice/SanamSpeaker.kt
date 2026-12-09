package com.sanamsajid.ai.voice

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

class SanamSpeaker(
    context: Context,
    private val onSpeakingStateChanged: ((Boolean) -> Unit)? = null
) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private var activeProfileTag: String? = null
    private var activeVoiceId: String? = null
    private var pendingSpeech: Triple<String, String, Boolean>? = null
    private var isReleased = false

    private val settleSpeakingFalseRunnable = Runnable {
        if (!isReleased) {
            updateSpeakingState(false)
        }
    }

    private fun updateSpeakingState(speaking: Boolean) {
        mainHandler.removeCallbacks(settleSpeakingFalseRunnable)
        if (_isSpeaking.value != speaking) {
            _isSpeaking.value = speaking
            onSpeakingStateChanged?.invoke(speaking)
        }
    }

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (isReleased) return@TextToSpeech

        if (status == TextToSpeech.SUCCESS) {
            _isReady.value = true
            configureVoiceProfile("hi-IN")

            // اگر انجن ریڈی ہونے سے پہلے کوئی جملہ آیا تھا تو اسے اب چلائیں
            pendingSpeech?.let { (text, tag, flushQueue) ->
                pendingSpeech = null
                speak(text, tag, flushQueue)
            }
        } else {
            _isReady.value = false
            updateSpeakingState(false)
        }
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (isReleased) return
                mainHandler.post {
                    if (!isReleased) {
                        updateSpeakingState(true)
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                if (isReleased) return
                // اسپیکر کی آواز ختم ہونے کے بعد ایک مختصر سانس لینے کا وقفہ
                mainHandler.postDelayed(settleSpeakingFalseRunnable, 220L)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (isReleased) return
                mainHandler.post {
                    if (!isReleased) {
                        updateSpeakingState(false)
                    }
                }
            }
        })
    }

    private fun configureVoiceProfile(preferredTag: String): Boolean {
        if (activeProfileTag == preferredTag && activeVoiceId != null && tts.voice?.name == activeVoiceId) {
            return true
        }

        val candidateLocales = listOf(
            Locale.forLanguageTag(preferredTag),
            Locale.forLanguageTag("hi-IN"),
            Locale.forLanguageTag("en-IN"),
            Locale.US,
            Locale.getDefault()
        ).distinctBy { it.toLanguageTag() }

        for (locale in candidateLocales) {
            val availability = try {
                tts.isLanguageAvailable(locale)
            } catch (_: Exception) {
                TextToSpeech.LANG_NOT_SUPPORTED
            }

            if (availability == TextToSpeech.LANG_AVAILABLE ||
                availability == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                availability == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
            ) {
                val bestVoice = selectBestVoiceFor(locale)
                if (bestVoice != null) {
                    tts.voice = bestVoice
                    activeVoiceId = bestVoice.name
                } else {
                    tts.language = locale
                    activeVoiceId = tts.voice?.name
                }

                // لائیو کال جیسی صاف اور فطری رفتار و پچ
                tts.setSpeechRate(1.05f)
                tts.setPitch(1.04f)
                activeProfileTag = preferredTag
                return true
            }
        }

        return false
    }

    private fun selectBestVoiceFor(targetLocale: Locale): Voice? {
        val voices = try {
            tts.voices ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }

        val matchingVoices = voices.filter { voice ->
            voice.locale.language.equals(targetLocale.language, ignoreCase = true)
        }

        if (matchingVoices.isEmpty()) return null

        // ترجیح: آف لائن/لوکل وائس جو نیٹ ورک پر مکمل منحصر نہ ہو اور کوالٹی بہتر ہو
        return matchingVoices.sortedWith(
            compareBy<Voice> { it.isNetworkConnectionRequired }
                .thenByDescending { it.locale.country.equals(targetLocale.country, ignoreCase = true) }
                .thenByDescending { it.quality }
        ).firstOrNull()
    }

    private fun prepareNaturalText(rawText: String): String {
        var text = rawText.trim()
        if (text.isEmpty()) return ""

        // مارک ڈاؤن یا غیر ضروری علامات کی صفائی تاکہ جملہ رواں پڑھا جائے
        text = text
            .replace(Regex("[*_`~#]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val replacements = listOf(
            Regex("\\bAssalam-o-Alaikum\\b", RegexOption.IGNORE_CASE) to "Assalamu alaikum",
            Regex("\\bmain\\b", RegexOption.IGNORE_CASE) to "main",
            Regex("\\bhoon\\b", RegexOption.IGNORE_CASE) to "hoon",
            Regex("\\bkaroon gi\\b", RegexOption.IGNORE_CASE) to "karoongi",
            Regex("\\bkaroon\\b", RegexOption.IGNORE_CASE) to "karoon"
        )

        for ((pattern, replacement) in replacements) {
            text = text.replace(pattern, replacement)
        }

        return text
    }

    fun speak(text: String, preferredTag: String = "hi-IN", flushQueue: Boolean = true) {
        if (isReleased) return

        val preparedText = prepareNaturalText(text)
        if (preparedText.isEmpty()) return

        if (!_isReady.value) {
            pendingSpeech = Triple(preparedText, preferredTag, flushQueue)
            return
        }

        configureVoiceProfile(preferredTag)
        val utteranceId = UUID.randomUUID().toString()
        val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val params = Bundle()

        updateSpeakingState(true)
        val result = tts.speak(preparedText, queueMode, params, utteranceId)
        if (result == TextToSpeech.ERROR) {
            updateSpeakingState(false)
        }
    }

    fun stop() {
        pendingSpeech = null
        mainHandler.removeCallbacks(settleSpeakingFalseRunnable)
        if (_isReady.value) {
            try {
                tts.stop()
            } catch (_: Exception) {
            }
        }
        updateSpeakingState(false)
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        stop()
        try {
            tts.shutdown()
        } catch (_: Exception) {
        }
        _isReady.value = false
    }
}
