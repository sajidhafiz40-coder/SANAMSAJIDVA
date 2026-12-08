package com.sanamsajid.ai.apps

enum class DeviceActionType {
    SETTINGS,
    WIFI_SETTINGS,
    BLUETOOTH_SETTINGS,
    DISPLAY_SETTINGS,
    SOUND_SETTINGS,
    BATTERY_SETTINGS,
    CAMERA,
    ALARM,
    DIAL_PAD
}

sealed interface ParsedCommand {
    data class OpenApp(
        val appName: String,
        val rawText: String
    ) : ParsedCommand

    data class DeviceAction(
        val actionType: DeviceActionType,
        val label: String,
        val rawText: String
    ) : ParsedCommand

    data class GeneralQuery(
        val text: String
    ) : ParsedCommand
}

class AppCommandParser {

    private val openVerbsRegex = Regex(
        pattern = "\\b(kholo|khol|open|chalao|chala|start|launch|dikhao|dikha|on karo|on kar)\\b",
        option = RegexOption.IGNORE_CASE
    )

    private val fillerWordsRegex = Regex(
        pattern = "\\b(please|plz| Zara|zara|abhi|jaldi|meri|mera|wali|app|application|ko|ki|ka|ke|karo|kar|do|dena|de)\\b",
        option = RegexOption.IGNORE_CASE
    )

    fun parse(spokenText: String): ParsedCommand {
        val original = spokenText.trim()
        if (original.isEmpty()) {
            return ParsedCommand.GeneralQuery("")
        }

        val normalized = original
            .lowercase()
            .replace(Regex("[^a-z0-9\\s\\u0600-\\u06FF-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // 1. ڈیوائس سیٹنگز اور عام سسٹم اسکرینز کی پہچان
        detectDeviceAction(normalized, original)?.let { return it }

        // 2. ایپ کھولنے کی کمانڈ کی پہچان
        if (openVerbsRegex.containsMatchIn(normalized)) {
            val cleanedTarget = normalized
                .replace(openVerbsRegex, " ")
                .replace(fillerWordsRegex, " ")
                .replace(Regex("\\s+"), " ")
                .trim()

            if (cleanedTarget.isNotEmpty() && cleanedTarget.length <= 40) {
                return ParsedCommand.OpenApp(
                    appName = cleanedTarget,
                    rawText = original
                )
            }
        }

        // 3. اگر واضح ایپ یا ڈیوائس کمانڈ نہ ہو تو عام گفتگو/سوال کے طور پر بھیجنا
        return ParsedCommand.GeneralQuery(original)
    }

    private fun detectDeviceAction(normalized: String, rawText: String): ParsedCommand.DeviceAction? {
        return when {
            normalized.contains("wifi") || normalized.contains("wi fi") || normalized.contains("وائی فائی") ->
                ParsedCommand.DeviceAction(DeviceActionType.WIFI_SETTINGS, "Wi-Fi settings", rawText)

            normalized.contains("bluetooth") || normalized.contains("بلوٹوتھ") ->
                ParsedCommand.DeviceAction(DeviceActionType.BLUETOOTH_SETTINGS, "Bluetooth settings", rawText)

            normalized.contains("battery") || normalized.contains("بیٹری") ->
                ParsedCommand.DeviceAction(DeviceActionType.BATTERY_SETTINGS, "Battery settings", rawText)

            normalized.contains("display") || normalized.contains("brightness") || normalized.contains("ڈسپلے") ->
                ParsedCommand.DeviceAction(DeviceActionType.DISPLAY_SETTINGS, "Display settings", rawText)

            normalized.contains("sound") || normalized.contains("volume") || normalized.contains("آواز") ->
                ParsedCommand.DeviceAction(DeviceActionType.SOUND_SETTINGS, "Sound settings", rawText)

            normalized.contains("camera") || normalized.contains("کیمرہ") ->
                ParsedCommand.DeviceAction(DeviceActionType.CAMERA, "Camera", rawText)

            normalized.contains("alarm") || normalized.contains("الارم") ->
                ParsedCommand.DeviceAction(DeviceActionType.ALARM, "Alarm", rawText)

            normalized.contains("dialer") || normalized.contains("dial") || normalized.contains("phone") || normalized.contains("ڈائلر") ->
                ParsedCommand.DeviceAction(DeviceActionType.DIAL_PAD, "Phone dialer", rawText)

            normalized.contains("settings") || normalized.contains("setting") || normalized.contains("سیٹنگز") || normalized.contains("سیٹنگ") ->
                ParsedCommand.DeviceAction(DeviceActionType.SETTINGS, "Settings", rawText)

            else -> null
        }
    }
}
