package com.sanamsajid.ai.brain

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SanamBrainPrefs(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences = createSecurePreferences(appContext)

    private val _settingsState = MutableStateFlow(loadSettings())
    val settingsState: StateFlow<BrainSettingsState> = _settingsState.asStateFlow()

    private fun createSecurePreferences(ctx: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(ctx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                ctx,
                PREFS_FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            ctx.getSharedPreferences("${PREFS_FILE_NAME}_fallback", Context.MODE_PRIVATE)
        }
    }

    fun loadSettings(): BrainSettingsState {
        val defaultPersona = SanamPersonaConfig()
        val defaultEleven = ElevenLabsVoiceConfig()
        val defaultGuide = DynamicActionGuide()
        val defaultModelId = GeminiModelCatalog.availableModels.first().id

        val geminiKey = prefs.getString(KEY_GEMINI_API_KEY, "").orEmpty().trim()
        val rawModelId = prefs.getString(KEY_SELECTED_MODEL_ID, defaultModelId).orEmpty().trim()
        val selectedModelId = GeminiModelCatalog.resolveModelId(rawModelId)

        val persona = SanamPersonaConfig(
            userAddressName = prefs.getString(KEY_USER_ADDRESS_NAME, defaultPersona.userAddressName)
                .orEmpty().ifBlank { defaultPersona.userAddressName },
            assistantName = prefs.getString(KEY_ASSISTANT_NAME, defaultPersona.assistantName)
                .orEmpty().ifBlank { defaultPersona.assistantName },
            assistantPersonality = prefs.getString(KEY_ASSISTANT_PERSONALITY, defaultPersona.assistantPersonality)
                .orEmpty().ifBlank { defaultPersona.assistantPersonality },
            userBehaviorRule = prefs.getString(KEY_USER_BEHAVIOR_RULE, defaultPersona.userBehaviorRule)
                .orEmpty().ifBlank { defaultPersona.userBehaviorRule }
        )

        val elevenLabs = ElevenLabsVoiceConfig(
            apiKey = prefs.getString(KEY_ELEVEN_API_KEY, defaultEleven.apiKey).orEmpty().trim(),
            voiceId = prefs.getString(KEY_ELEVEN_VOICE_ID, defaultEleven.voiceId).orEmpty().trim(),
            modelId = prefs.getString(KEY_ELEVEN_MODEL_ID, defaultEleven.modelId)
                .orEmpty().ifBlank { defaultEleven.modelId },
            enabled = prefs.getBoolean(KEY_ELEVEN_ENABLED, defaultEleven.enabled)
        )

        val actionGuide = DynamicActionGuide(
            customActionsSummary = prefs.getString(KEY_CUSTOM_ACTIONS_SUMMARY, defaultGuide.customActionsSummary)
                .orEmpty().ifBlank { defaultGuide.customActionsSummary },
            extraNotes = prefs.getString(KEY_EXTRA_ACTION_NOTES, defaultGuide.extraNotes).orEmpty()
        )

        return BrainSettingsState(
            geminiApiKey = geminiKey,
            selectedModelId = selectedModelId,
            persona = persona,
            elevenLabs = elevenLabs,
            actionGuide = actionGuide
        )
    }

    fun saveAllSettings(state: BrainSettingsState) {
        val normalizedModel = GeminiModelCatalog.resolveModelId(state.selectedModelId)
        val normalizedPersona = state.persona.copy(
            userAddressName = state.persona.userAddressName.trim().ifBlank { "Mere Sajid" },
            assistantName = state.persona.assistantName.trim().ifBlank { "Sanam" },
            assistantPersonality = state.persona.assistantPersonality.trim()
                .ifBlank { SanamPersonaConfig().assistantPersonality },
            userBehaviorRule = state.persona.userBehaviorRule.trim()
                .ifBlank { SanamPersonaConfig().userBehaviorRule }
        )
        val normalizedEleven = state.elevenLabs.copy(
            apiKey = state.elevenLabs.apiKey.trim(),
            voiceId = state.elevenLabs.voiceId.trim(),
            modelId = state.elevenLabs.modelId.trim().ifBlank { "eleven_multilingual_v2" }
        )
        val normalizedGuide = state.actionGuide.copy(
            customActionsSummary = state.actionGuide.customActionsSummary.trim()
                .ifBlank { DynamicActionGuide().customActionsSummary },
            extraNotes = state.actionGuide.extraNotes.trim()
        )

        prefs.edit()
            .putString(KEY_GEMINI_API_KEY, state.geminiApiKey.trim())
            .putString(KEY_SELECTED_MODEL_ID, normalizedModel)
            .putString(KEY_USER_ADDRESS_NAME, normalizedPersona.userAddressName)
            .putString(KEY_ASSISTANT_NAME, normalizedPersona.assistantName)
            .putString(KEY_ASSISTANT_PERSONALITY, normalizedPersona.assistantPersonality)
            .putString(KEY_USER_BEHAVIOR_RULE, normalizedPersona.userBehaviorRule)
            .putString(KEY_ELEVEN_API_KEY, normalizedEleven.apiKey)
            .putString(KEY_ELEVEN_VOICE_ID, normalizedEleven.voiceId)
            .putString(KEY_ELEVEN_MODEL_ID, normalizedEleven.modelId)
            .putBoolean(KEY_ELEVEN_ENABLED, normalizedEleven.enabled)
            .putString(KEY_CUSTOM_ACTIONS_SUMMARY, normalizedGuide.customActionsSummary)
            .putString(KEY_EXTRA_ACTION_NOTES, normalizedGuide.extraNotes)
            .apply()

        _settingsState.value = BrainSettingsState(
            geminiApiKey = state.geminiApiKey.trim(),
            selectedModelId = normalizedModel,
            persona = normalizedPersona,
            elevenLabs = normalizedEleven,
            actionGuide = normalizedGuide
        )
    }

    fun updateGeminiCredentials(apiKey: String, modelId: String) {
        saveAllSettings(
            _settingsState.value.copy(
                geminiApiKey = apiKey,
                selectedModelId = modelId
            )
        )
    }

    fun updatePersona(persona: SanamPersonaConfig) {
        saveAllSettings(_settingsState.value.copy(persona = persona))
    }

    fun updateElevenLabs(elevenLabs: ElevenLabsVoiceConfig) {
        saveAllSettings(_settingsState.value.copy(elevenLabs = elevenLabs))
    }

    fun updateActionGuide(actionGuide: DynamicActionGuide) {
        saveAllSettings(_settingsState.value.copy(actionGuide = actionGuide))
    }

    fun clearApiKeys() {
        saveAllSettings(
            _settingsState.value.copy(
                geminiApiKey = "",
                elevenLabs = _settingsState.value.elevenLabs.copy(apiKey = "", enabled = false)
            )
        )
    }

    fun resetPersonaAndActionGuide() {
        saveAllSettings(
            _settingsState.value.copy(
                persona = SanamPersonaConfig(),
                actionGuide = DynamicActionGuide()
            )
        )
    }

    companion object {
        private const val PREFS_FILE_NAME = "sanam_brain_secure_prefs"

        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_SELECTED_MODEL_ID = "selected_model_id"

        private const val KEY_USER_ADDRESS_NAME = "user_address_name"
        private const val KEY_ASSISTANT_NAME = "assistant_name"
        private const val KEY_ASSISTANT_PERSONALITY = "assistant_personality"
        private const val KEY_USER_BEHAVIOR_RULE = "user_behavior_rule"

        private const val KEY_ELEVEN_API_KEY = "eleven_api_key"
        private const val KEY_ELEVEN_VOICE_ID = "eleven_voice_id"
        private const val KEY_ELEVEN_MODEL_ID = "eleven_model_id"
        private const val KEY_ELEVEN_ENABLED = "eleven_enabled"

        private const val KEY_CUSTOM_ACTIONS_SUMMARY = "custom_actions_summary"
        private const val KEY_EXTRA_ACTION_NOTES = "extra_action_notes"
    }
}
