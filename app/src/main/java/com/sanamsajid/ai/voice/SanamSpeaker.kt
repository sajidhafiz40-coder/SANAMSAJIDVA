package com.sanamsajid.ai.voice

import android.content.Context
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
    private var isReady = false

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            isReady = true
            configureVoiceProfile("hi-IN")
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
        val candidateLocales = listOf(
            Locale.forLanguageTag(preferredTag),
            Locale.forLanguageTag("hi-IN"),
            Locale.forLanguageTag("en-IN"),
            Locale.US,
            Locale.getDefault()
        ).distinctBy { it.toLanguageTag() }

        for (locale in candidateLocales) {
            val availability = tts.isLanguageAvailable(locale)
            if (availability == TextToSpeech.LANG_AVAILABLE ||
                availability == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                availability == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
            ) {
                val bestVoice = selectBestVoiceFor(locale)
                if (bestVoice != null) {
                    tts.voice = bestVoice
                } else {
                    tts.language = locale
                }

                // صاف اور فطری لہجے کے لیے رفتار اور پچ کا متوازن انتخاب
                tts.setSpeechRate(1.05f)
                tts.setPitch(1.04f)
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

        // ترجیح: آف لائن/لوکل دستیاب وائس جو نیٹ ورک پر مکمل منحصر نہ ہو
        return matchingVoices.sortedWith(
            compareBy<Voice> { it.isNetworkConnectionRequired }
                .thenByDescending { it.locale.country.equals(targetLocale.country, ignoreCase = true) }
                .thenBy { it.quality }
        ).firstOrNull()
    }

    private fun prepareNaturalRomanUrdu(rawText: String): String {
        var text = rawText.trim()
        if (text.isEmpty()) return ""

        // غیر ضروری رموزِ اوقاف کی صفائی تاکہ جملہ رواں پڑھا جائے
        text = text
            .replace(Regex("[*_`~#]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // رومن اردو کے چند عام الفاظ کو زیادہ واضح صوتی ادائیگی کے لیے ہموار کرنا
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

    fun speak(text: String, preferredTag: String = "hi-IN") {
        val preparedText = prepareNaturalRomanUrdu(text)
        if (preparedText.isEmpty() || !isReady) return

        configureVoiceProfile(preferredTag)
        val utteranceId = UUID.randomUUID().toString()
        tts.speak(preparedText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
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
