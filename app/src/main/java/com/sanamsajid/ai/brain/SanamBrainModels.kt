package com.sanamsajid.ai.brain

data class GeminiModelOption(
    val id: String,
    val displayName: String,
    val description: String,
    val isRecommended: Boolean = false
)

object GeminiModelCatalog {
    // یہاں ضرورت کے مطابق مزید ماڈلز شامل یا اپڈیٹ کیے جا سکتے ہیں
    val availableModels: List<GeminiModelOption> = listOf(
        GeminiModelOption(
            id = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            description = "Tez aur rozmarra voice baat-cheet wa actions ke liye behtar",
            isRecommended = true
        ),
        GeminiModelOption(
            id = "gemini-2.5-flash-lite",
            displayName = "Gemini 2.5 Flash-Lite",
            description = "Bahut kam latency aur mukhtasar/tez jawab ke liye",
            isRecommended = false
        ),
        GeminiModelOption(
            id = "gemini-2.5-pro",
            displayName = "Gemini 2.5 Pro",
            description = "Gehri samajh aur pechida hadayat samajhne ke liye",
            isRecommended = false
        ),
        GeminiModelOption(
            id = "gemini-2.0-flash",
            displayName = "Gemini 2.0 Flash",
            description = "Tez jawab aur aam voice guftagu ke liye",
            isRecommended = false
        ),
        GeminiModelOption(
            id = "gemini-2.0-flash-lite",
            displayName = "Gemini 2.0 Flash-Lite",
            description = "Halka aur tez response model",
            isRecommended = false
        ),
        GeminiModelOption(
            id = "gemini-1.5-flash",
            displayName = "Gemini 1.5 Flash",
            description = "Aam guftagu aur mukhtasar jawab ke liye",
            isRecommended = false
        ),
        GeminiModelOption(
            id = "gemini-1.5-pro",
            displayName = "Gemini 1.5 Pro",
            description = "Tafseeli samajh aur gehre jawab ke liye",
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
    // صارف مستقبل میں ایپ کی سیٹنگز سے نئے ایکشنز/ٹریگرز یہاں بیان کر سکے گا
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
