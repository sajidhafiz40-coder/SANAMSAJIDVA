package com.sanamsajid.ai.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

class SanamSpeaker(context: Context) {

    private val appContext = context.applicationContext

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private var activeProfileTag: String? = null
    private var activeVoiceId: String? = null
    private var pendingSpeech: Pair<String, String>? = null

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            _isReady.value = true
            configureVoiceProfile("hi-IN")

            // اگر انجن ریڈی ہونے سے پہلے کوئی جملہ آیا تھا تو اسے اب چلائیں
            pendingSpeech?.let { (text, tag) ->
                pendingSpeech = null
                speak(text, tag)
            }
        } else {
            _isReady.value = false
            _isSpeaking.value = false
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
        val preparedText = prepareNaturalText(text)
        if (preparedText.isEmpty()) return

        if (!_isReady.value) {
            pendingSpeech = preparedText to preferredTag
            return
        }

        configureVoiceProfile(preferredTag)
        val utteranceId = UUID.randomUUID().toString()
        val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val params = Bundle()

        _isSpeaking.value = true
        val result = tts.speak(preparedText, queueMode, params, utteranceId)
        if (result == TextToSpeech.ERROR) {
            _isSpeaking.value = false
        }
    }

    fun stop() {
        pendingSpeech = null
        if (_isReady.value) {
            try {
                tts.stop()
            } catch (_: Exception) {
            }
        }
        _isSpeaking.value = false
    }

    fun release() {
        stop()
        try {
            tts.shutdown()
        } catch (_: Exception) {
        }
        _isReady.value = false
    }
}
