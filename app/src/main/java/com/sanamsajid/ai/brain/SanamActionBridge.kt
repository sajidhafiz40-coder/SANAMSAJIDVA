package com.sanamsajid.ai.brain

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

class SanamActionBridge(
    private val context: Context,
    private val prefs: SanamBrainPrefs,
    private val geminiEngine: SanamGeminiEngine
) {

    interface ActionExecutionListener {
        fun onOpenApp(target: String, decision: SanamBrainDecision): Boolean
        fun onStopAssistant(decision: SanamBrainDecision)
        fun onQuietStandby(decision: SanamBrainDecision)
        fun onCustomAction(actionName: String, target: String, decision: SanamBrainDecision): Boolean
        fun onSpeakWithLocalTts(text: String, decision: SanamBrainDecision)
        fun onPlayAudioFile(audioFile: File, decision: SanamBrainDecision)
        fun onSpeakingStateChanged(isSpeaking: Boolean)
        fun onDecisionReady(decision: SanamBrainDecision)
    }

    suspend fun handleUtterance(
        userText: String,
        listener: ActionExecutionListener,
        settingsOverride: BrainSettingsState? = null
    ): SanamBrainDecision = withContext(Dispatchers.Main) {
        val settings = settingsOverride ?: prefs.loadSettings()
        val decision = geminiEngine.processUtterance(
            userText = userText,
            settingsOverride = settings
        )

        listener.onDecisionReady(decision)

        var actionHandled = false
        when (decision.actionType) {
            SanamActionType.NONE -> {
                actionHandled = true
            }

            SanamActionType.OPEN_APP -> {
                actionHandled = listener.onOpenApp(decision.actionTarget, decision)
            }

            SanamActionType.STOP_ASSISTANT -> {
                listener.onStopAssistant(decision)
                actionHandled = true
            }

            SanamActionType.QUIET_STANDBY -> {
                listener.onQuietStandby(decision)
                actionHandled = true
            }

            SanamActionType.CUSTOM_ACTION -> {
                actionHandled = listener.onCustomAction(
                    actionName = decision.actionName,
                    target = decision.actionTarget,
                    decision = decision
                )
            }
        }

        val finalReply = if (!actionHandled && decision.actionType != SanamActionType.NONE) {
            val addressName = settings.persona.userAddressName.ifBlank { "Mere Sajid" }
            val fallbackMsg = "$addressName, yeh action abhi controller mein mukammal tor par connect nahi ho saka."
            if (decision.spokenReply.isBlank()) fallbackMsg else "${decision.spokenReply} $fallbackMsg"
        } else {
            decision.spokenReply
        }

        if (!decision.shouldStayQuiet && finalReply.isNotBlank()) {
            speakReply(
                text = finalReply,
                elevenConfig = settings.elevenLabs,
                decision = decision,
                listener = listener
            )
        }

        decision
    }

    private suspend fun speakReply(
        text: String,
        elevenConfig: ElevenLabsVoiceConfig,
        decision: SanamBrainDecision,
        listener: ActionExecutionListener
    ) {
        listener.onSpeakingStateChanged(true)
        try {
            if (elevenConfig.isReadyToUse()) {
                val synthesizedFile = withContext(Dispatchers.IO) {
                    synthesizeElevenLabsSpeech(text = text, config = elevenConfig)
                }
                if (synthesizedFile != null && synthesizedFile.exists()) {
                    listener.onPlayAudioFile(synthesizedFile, decision)
                    return
                }
            }
            listener.onSpeakWithLocalTts(text, decision)
        } finally {
            // اصل پلے بیک ختم ہونے پر MainActivity / Speaker سے بھی state sync کی جا سکتی ہے
            listener.onSpeakingStateChanged(false)
        }
    }

    private fun synthesizeElevenLabsSpeech(
        text: String,
        config: ElevenLabsVoiceConfig
    ): File? {
        var connection: HttpURLConnection? = null
        return try {
            val endpoint = URL("https://api.elevenlabs.io/v1/text-to-speech/${config.voiceId}")
            connection = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("xi-api-key", config.apiKey)
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "audio/mpeg")
            }

            val body = JSONObject().apply {
                put("text", text)
                put("model_id", config.modelId.ifBlank { "eleven_multilingual_v2" })
            }

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body.toString())
                writer.flush()
            }

            if (connection.responseCode !in 200..299) {
                return null
            }

            val outFile = File(context.cacheDir, "sanam_eleven_reply.mp3")
            connection.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }

            if (outFile.length() > 0L) outFile else null
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
