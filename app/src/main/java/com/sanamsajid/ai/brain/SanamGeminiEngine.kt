package com.sanamsajid.ai.brain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class SanamGeminiEngine(
    private val prefs: SanamBrainPrefs
) {

    suspend fun processUtterance(
        userText: String,
        settingsOverride: BrainSettingsState? = null
    ): SanamBrainDecision = withContext(Dispatchers.IO) {
        val cleanedInput = userText.trim()
        val settings = settingsOverride ?: prefs.loadSettings()
        val addressName = settings.persona.userAddressName.ifBlank { "Mere Sajid" }
        val assistantName = settings.persona.assistantName.ifBlank { "Sanam" }

        if (cleanedInput.isBlank()) {
            return@withContext SanamBrainDecision(
                spokenReply = "",
                actionType = SanamActionType.NONE,
                shouldStayQuiet = true
            )
        }

        if (!settings.hasGeminiKey()) {
            return@withContext SanamBrainDecision(
                spokenReply = "$addressName, $assistantName ki Gemini API key abhi set nahi hai. Settings mein ja kar key lagayein.",
                actionType = SanamActionType.NONE,
                usedFallbackParser = true
            )
        }

        val modelId = GeminiModelCatalog.resolveModelId(settings.selectedModelId)
        val systemPrompt = buildSystemPrompt(settings)
        val userPrompt = buildUserPrompt(cleanedInput)

        var connection: HttpURLConnection? = null
        try {
            val endpoint = URL(
                "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=${settings.geminiApiKey}"
            )
            connection = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val payload = JSONObject().apply {
                put(
                    "systemInstruction",
                    JSONObject().apply {
                        put(
                            "parts",
                            org.json.JSONArray().put(
                                JSONObject().put("text", systemPrompt)
                            )
                        )
                    }
                )
                put(
                    "contents",
                    org.json.JSONArray().put(
                        JSONObject().apply {
                            put("role", "user")
                            put(
                                "parts",
                                org.json.JSONArray().put(
                                    JSONObject().put("text", userPrompt)
                                )
                            )
                        }
                    )
                )
                put(
                    "generationConfig",
                    JSONObject().apply {
                        put("temperature", 0.65)
                        put("responseMimeType", "application/json")
                    }
                )
            }

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val rawResponse = stream?.let { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()

            if (code !in 200..299) {
                return@withContext SanamBrainDecision(
                    spokenReply = "$addressName, Gemini se rabta mein masla aaya (code $code). Thori dair baad koshish karein.",
                    actionType = SanamActionType.NONE,
                    usedFallbackParser = true
                )
            }

            val modelText = extractCandidateText(rawResponse)
            if (modelText.isBlank()) {
                return@withContext SanamBrainDecision(
                    spokenReply = "$addressName, mujhe jawab samajh nahi aaya, baraye meharbani dobara kahein.",
                    actionType = SanamActionType.NONE,
                    usedFallbackParser = true
                )
            }

            parseDecisionFromModelText(
                rawModelText = modelText,
                defaultAddressName = addressName
            )
        } catch (_: Exception) {
            SanamBrainDecision(
                spokenReply = "$addressName, abhi network ya brain response mein rukawat aayi hai.",
                actionType = SanamActionType.NONE,
                usedFallbackParser = true
            )
        } finally {
            connection?.disconnect()
        }
    }

    fun buildSystemPrompt(settings: BrainSettingsState): String {
        val persona = settings.persona
        val guide = settings.actionGuide
        val extraNotesSection = if (guide.extraNotes.isNotBlank()) {
            "\nAdditional Action & Behavior Notes:\n${guide.extraNotes.trim()}"
        } else {
            ""
        }

        return """
You are ${persona.assistantName.trim().ifBlank { "Sanam" }}, a smart, context-aware voice assistant for "${persona.userAddressName.trim().ifBlank { "Mere Sajid" }}".

Assistant Identity & Personality:
${persona.assistantPersonality.trim()}

How To Treat The User (Behavior Rule):
${persona.userBehaviorRule.trim()}

Available Actions & Dynamic Trigger Guide (Understand user intent naturally, not just rigid exact words):
${guide.customActionsSummary.trim()}$extraNotesSection

Decision Rules:
1. Understand what the user truly means in natural conversation. Do NOT force an action if the user is just chatting, asking a question, or sharing feelings.
2. When the user wants an action performed, choose the matching actionType:
   - "NONE": Normal conversation / reply only.
   - "OPEN_APP": Opening an app, screen, or feature. Put target app/feature in "actionTarget".
   - "STOP_ASSISTANT": Stopping or turning off voice listening/assistant.
   - "QUIET_STANDBY": Staying quiet / not interrupting when asked to be quiet or when other media/activity is happening.
   - "CUSTOM_ACTION": Any other action described in the Available Actions guide. Put action key in "actionName" and details/target in "actionTarget".
3. Always respond strictly as a single valid JSON object with these exact keys:
   {
     "spokenReply": "Natural reply matching your persona and addressing the user appropriately",
     "actionType": "NONE | OPEN_APP | STOP_ASSISTANT | QUIET_STANDBY | CUSTOM_ACTION",
     "actionName": "",
     "actionTarget": "",
     "shouldStayQuiet": false
   }
        """.trimIndent()
    }

    private fun buildUserPrompt(userText: String): String {
        return "User said: \"$userText\""
    }

    private fun extractCandidateText(rawJson: String): String {
        return try {
            val root = JSONObject(rawJson)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val firstCandidate = candidates.optJSONObject(0) ?: return ""
            val content = firstCandidate.optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val partObj = parts.optJSONObject(i) ?: continue
                val text = partObj.optString("text", "")
                if (text.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append("\n")
                    sb.append(text)
                }
            }
            sb.toString().trim()
        } catch (_: Exception) {
            ""
        }
    }

    internal fun parseDecisionFromModelText(
        rawModelText: String,
        defaultAddressName: String
    ): SanamBrainDecision {
        val cleanedJson = stripMarkdownFences(rawModelText)
        return try {
            val obj = JSONObject(cleanedJson)
            val rawType = obj.optString("actionType", "NONE").trim().uppercase()
            val actionType = when (rawType) {
                "OPEN_APP" -> SanamActionType.OPEN_APP
                "STOP_ASSISTANT" -> SanamActionType.STOP_ASSISTANT
                "QUIET_STANDBY" -> SanamActionType.QUIET_STANDBY
                "CUSTOM_ACTION" -> SanamActionType.CUSTOM_ACTION
                else -> SanamActionType.NONE
            }

            val actionName = obj.optString("actionName", "").trim()
            val actionTarget = obj.optString("actionTarget", "").trim()
            val stayQuiet = obj.optBoolean("shouldStayQuiet", actionType == SanamActionType.QUIET_STANDBY)
            val spokenReply = obj.optString("spokenReply", "").trim().ifBlank {
                if (stayQuiet) "" else "$defaultAddressName, ji main samajh gayi."
            }

            SanamBrainDecision(
                spokenReply = spokenReply,
                actionType = actionType,
                actionName = actionName,
                actionTarget = actionTarget,
                shouldStayQuiet = stayQuiet,
                usedFallbackParser = false
            )
        } catch (_: Exception) {
            SanamBrainDecision(
                spokenReply = cleanedJson.ifBlank { "$defaultAddressName, ji main sun rahi hoon." },
                actionType = SanamActionType.NONE,
                usedFallbackParser = true
            )
        }
    }

    private fun stripMarkdownFences(text: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val withoutFirstLine = trimmed.substringAfter("\n", missingDelimiterValue = trimmed)
        val closingIndex = withoutFirstLine.lastIndexOf("```")
        return if (closingIndex >= 0) {
            withoutFirstLine.substring(0, closingIndex).trim()
        } else {
            withoutFirstLine.trim()
        }
    }
}
