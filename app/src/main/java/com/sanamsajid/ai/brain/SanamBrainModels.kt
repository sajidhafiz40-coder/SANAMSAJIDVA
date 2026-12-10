package com.sanamsajid.ai.brain

data class GeminiModelOption(
    val id: String,
    val displayName: String,
    val description: String,
    val isRecommended: Boolean = false
)

object GeminiModelCatalog {
    val availableModels: List<GeminiModelOption> = listOf(
        GeminiModelOption(
            id = "gemini-3.8-flash",
            displayName = "gemini-3.8-flash (Flash)",
            description = "Tez jawab aur rozmarra voice baat-cheet / actions ke liye",
            isRecommended = true
        ),
        GeminiModelOption(
            id = "gemini-4-hydrogen",
            displayName = "gemini-4-hydrogen (Free / Fast)",
            description = "Fast aur mukhtasar/tez response ke liye",
            isRecommended = false
        ),
        GeminiModelOption(
            id = "gemini-3.5-flash-lite",
            displayName = "gemini-3.5-flash-lite (Lite)",
            description = "Kam latency aur halka/tez jawab ke liye",
            isRecommended = false
        ),
        GeminiModelOption(
            id = "gemini-4-neon",
            displayName = "gemini-4-neon (Deeper)",
            description = "Gehri samajh aur behtar context ke liye",
            isRecommended = false
        ),
        GeminiModelOption(
            id = "gemini-4-argon",
            displayName = "gemini-4-argon (Reasoning)",
            description = "Gehri soch, logic aur pechida hadayat ke liye",
            isRecommended = false
        )
    )

    fun resolveModelId(modelId: String?): String {
        val cleaned = modelId?.trim().orEmpty()
        if (cleaned.isBlank()) return availableModels.first().id
        return availableModels.firstOrNull { it.id.equals(cleaned, ignoreCase = true) }?.id ?: cleaned
    }

    fun findById(modelId: String?): GeminiModelOption {
        val cleaned = modelId?.trim().orEmpty()
        if (cleaned.isBlank()) return availableModels.first()
        return availableModels.firstOrNull { it.id.equals(cleaned, ignoreCase = true) }
            ?: GeminiModelOption(
                id = cleaned,
                displayName = cleaned,
                description = "Custom / Manual Model ID",
                isRecommended = false
            )
    }
}

data class SanamPersonaConfig(
    val userAddressName: String = "Mere Sajid",
    val assistantName: String = "Sanam",
    val assistantPersonality: String = "Main aik samajhdar, narm-mizaj, wafadar aur madadgar AI saathi hoon jo baat ka matlab foran samajhti hai.",
    val userBehaviorRule: String = "Jab main aam baat karoon to pur-sukoon aur qareebi lehje mein jawab do; jab kisi kaam ya action ka ishara doon to bina faltu behas ke foran action trigger karo; agar phone par koi aur media ya kaam chal raha ho to khamosh ya ihtiyat se raho."
)

data class ElevenLabsVoiceConfig(
    val apiKey: String = "",
    val voiceId: String = "",
    val modelId: String = "eleven_multilingual_v2",
    val enabled: Boolean = false
) {
    fun isReadyToUse(): Boolean = enabled && apiKey.isNotBlank() && voiceId.isNotBlank()
}

data class DynamicActionGuide(
    val customActionsSummary: String = """
        - OPEN_APP: Kisi app ya feature ko kholne ki darkhwast (target mein app ya feature ka naam dein).
        - STOP_ASSISTANT: Voice session ya assistant ko rokne/khamosh karne ki darkhwast.
        - CONVERSATION_ONLY: Sirf baat-cheet, sawal, shairi, ya aam guftagu (koi app/system action zaroori nahi).
        - QUIET_STANDBY: Jab user kahe ke abhi chup raho ya doosri awaaz/kaam ke dauran tang na karo.
    """.trimIndent(),
    val extraNotes: String = ""
)

data class BrainSettingsState(
    val geminiApiKey: String = "",
    val selectedModelId: String = GeminiModelCatalog.availableModels.first().id,
    val persona: SanamPersonaConfig = SanamPersonaConfig(),
    val elevenLabs: ElevenLabsVoiceConfig = ElevenLabsVoiceConfig(),
    val actionGuide: DynamicActionGuide = DynamicActionGuide()
) {
    fun hasGeminiKey(): Boolean = geminiApiKey.isNotBlank()
}

enum class SanamActionType {
    NONE,
    OPEN_APP,
    STOP_ASSISTANT,
    QUIET_STANDBY,
    CUSTOM_ACTION
}

data class SanamBrainDecision(
    val spokenReply: String,
    val actionType: SanamActionType = SanamActionType.NONE,
    val actionName: String = "",
    val actionTarget: String = "",
    val shouldStayQuiet: Boolean = false,
    val usedFallbackParser: Boolean = false
)
