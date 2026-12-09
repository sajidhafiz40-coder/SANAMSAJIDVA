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

enum class GlobalControlType {
    BACK,
    HOME,
    RECENTS,
    CLOSE_CURRENT,
    RETURN_TO_SANAM
}

sealed interface ParsedCommand {
    data class OpenApp(
        val appName: String,
        val rawText: String
    ) : ParsedCommand

    data class SearchInApp(
        val appName: String,
        val query: String,
        val rawText: String
    ) : ParsedCommand

    data class DeviceAction(
        val actionType: DeviceActionType,
        val label: String,
        val rawText: String
    ) : ParsedCommand

    data class GlobalAction(
        val actionType: GlobalControlType,
        val rawText: String
    ) : ParsedCommand

    data class GeneralQuery(
        val text: String,
        val rawText: String = text
    ) : ParsedCommand
}

class AppCommandParser {

    private val openVerbsRegex = Regex(
        pattern = "(?:\\b(?:kholo|khol|open|chalao|chala|start|launch|dikhao|dikha|on karo|on kar|dekhna hai|dekhna chahta hoon|dekhna chahti hoon|dekhna hai mujhe|chalana hai)\\b|کھولو|کھول|چلاؤ|چلا|دکھاؤ|دیکھنا ہے|دیکھنا چاہتا ہوں|چلانا ہے)",
        option = RegexOption.IGNORE_CASE
    )

    private val searchKeywordsRegex = Regex(
        pattern = "(?:\\b(?:search|find|dhoondo|dhoond|talash|dekho|dekh)\\b|سرچ|ڈھونڈو|تلاش)",
        option = RegexOption.IGNORE_CASE
    )

    private val fillerWordsRegex = Regex(
        pattern = "(?:\\b(?:sanam|mere|meri|mera|mujhe|mujhko|woh|wo|ye|yeh|please|plz|zara|abhi|jaldi|wali|app|application|ko|ki|ka|ke|se|say|karo|kar|do|dena|de|par|per|mein|main|me|chahta|chahti|hoon|hun|hai|hain)\\b|صنم|مجھے|وہ|یہ|پلیز|ذرا|ابھی|جلدی|میری|میرا|ایپ|کو|کی|کا|کے|سے|کرو|کر|دو|پر|میں|چاہتا ہوں|ہے)",
        option = RegexOption.IGNORE_CASE
    )

    private val knownAppAliases = mapOf(
        "youtube" to "youtube",
        "یوٹیوب" to "youtube",
        "یو ٹیوب" to "youtube",
        "facebook" to "facebook",
        "فیس بک" to "facebook",
        "fb" to "facebook",
        "instagram" to "instagram",
        "انسٹاگرام" to "instagram",
        "insta" to "instagram",
        "whatsapp" to "whatsapp",
        "واٹس ایپ" to "whatsapp",
        "واٹسپ" to "whatsapp",
        "tiktok" to "tiktok",
        "ٹک ٹاک" to "tiktok",
        "google" to "google",
        "گوگل" to "google",
        "chrome" to "chrome",
        "کروم" to "chrome",
        "play store" to "play store",
        "پلے سٹور" to "play store",
        "maps" to "maps",
        "میپس" to "maps",
        "telegram" to "telegram",
        "ٹیلیگرام" to "telegram"
    )

    fun parse(spokenText: String): ParsedCommand {
        val original = spokenText.trim()
        if (original.isEmpty()) {
            return ParsedCommand.GeneralQuery("", "")
        }

        val normalized = original
            .lowercase()
            .replace(Regex("[^a-z0-9\\s\\u0600-\\u06FF-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // 1. گلوبل کنٹرول (Back, Home, Recents, Close/Band, Sanam ki screen par wapsi)
        detectGlobalAction(normalized, original)?.let { return it }

        // 2. ڈیوائس سیٹنگز اور عام سسٹم اسکرینز کی پہچان
        detectDeviceAction(normalized, original)?.let { return it }

        // 3. ایپ کے اندر سرچ کی کمانڈ
        detectSearchInApp(normalized, original)?.let { return it }

        // 4. ایپ کھولنے یا دیکھنے کی کمانڈ کی پہچان
        if (openVerbsRegex.containsMatchIn(normalized)) {
            val cleanedTarget = cleanTargetName(
                normalized
                    .replace(openVerbsRegex, " ")
            )

            if (cleanedTarget.isNotEmpty() && cleanedTarget.length <= 45) {
                return ParsedCommand.OpenApp(
                    appName = cleanedTarget,
                    rawText = original
                )
            }
        }

        // اگر جملہ صرف کسی جانی پہچانی ایپ کا نام اور "کھولو/دیکھنا" کے بغیر بھی مختصر ہو تو احتیاط سے دیکھیں
        val directApp = findKnownApp(normalized)
        if (directApp != null && normalized.split(" ").size <= 4 && !searchKeywordsRegex.containsMatchIn(normalized)) {
            return ParsedCommand.OpenApp(
                appName = directApp,
                rawText = original
            )
        }

        // 5. اگر کوئی واضح ایکشن کمانڈ نہ ہو تو عام گفتگو/سوال کے طور پر بھیجنا
        return ParsedCommand.GeneralQuery(text = original, rawText = original)
    }

    private fun detectGlobalAction(normalized: String, rawText: String): ParsedCommand.GlobalAction? {
        val wantsSanamScreen = Regex(
            pattern = "(?:\\b(?:apni screen|meri screen|sanam screen|sanam par|sanam wapas|sanam ko lao|wapas sanam|sanam khud band|khud band ho jao|band ho jao|chup raho|khamosh raho)\\b|اپنی سکرین|اپنی اسکرین|صنم واپس|صنم پر|خود بند ہو جاؤ|بند ہو جاؤ|خاموش رہو)",
            option = RegexOption.IGNORE_CASE
        ).containsMatchIn(normalized)
        if (wantsSanamScreen) {
            return ParsedCommand.GlobalAction(GlobalControlType.RETURN_TO_SANAM, rawText)
        }

        val wantsHome = Regex(
            pattern = "(?:\\b(?:home screen|home jao|home aao|ghar jao|go home)\\b|ہوم سکرین|ہوم اسکرین|ہوم جاؤ|ہوم)",
            option = RegexOption.IGNORE_CASE
        ).containsMatchIn(normalized) || normalized == "home"
        if (wantsHome) {
            return ParsedCommand.GlobalAction(GlobalControlType.HOME, rawText)
        }

        val wantsRecents = Regex(
            pattern = "(?:\\b(?:recent apps|recents|recent|overview|pichli apps)\\b|ریسنٹ ایپس|ریسنٹ|پچھلی ایپس)",
            option = RegexOption.IGNORE_CASE
        ).containsMatchIn(normalized)
        if (wantsRecents) {
            return ParsedCommand.GlobalAction(GlobalControlType.RECENTS, rawText)
        }

        val wantsBack = Regex(
            pattern = "(?:\\b(?:go back|step back|back karo|back kar|back jao|back aao|wapas aao|wapas jao|wapas kar|peeche jao|peeche aao|peeche karo|piche jao|piche karo|se wapas|say wapas)\\b|بیک کرو|بیک|واپس آؤ|واپس جاؤ|واپس|پیچھے جاؤ|پیچھے آؤ|پیچھے|سے واپس)",
            option = RegexOption.IGNORE_CASE
        ).containsMatchIn(normalized) || normalized == "back" || normalized == "wapas" || normalized == "peeche" || normalized == "piche"
        if (wantsBack) {
            return ParsedCommand.GlobalAction(GlobalControlType.BACK, rawText)
        }

        val wantsClose = Regex(
            pattern = "(?:\\b(?:band karo|band kar|close karo|close kar|exit karo|close app)\\b|بند کرو|بند کر|کلوز کرو)",
            option = RegexOption.IGNORE_CASE
        ).containsMatchIn(normalized)
        if (wantsClose) {
            return ParsedCommand.GlobalAction(GlobalControlType.CLOSE_CURRENT, rawText)
        }

        return null
    }

    private fun detectSearchInApp(normalized: String, rawText: String): ParsedCommand.SearchInApp? {
        if (!searchKeywordsRegex.containsMatchIn(normalized)) {
            return null
        }

        val matchedApp = findKnownApp(normalized) ?: "google"

        val cleanedQuery = normalized
            .replace(searchKeywordsRegex, " ")
            .replace(openVerbsRegex, " ")
            .replace(Regex(Regex.escape(matchedApp), RegexOption.IGNORE_CASE), " ")
            .replace(fillerWordsRegex, " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (cleanedQuery.isEmpty()) {
            return null
        }

        return ParsedCommand.SearchInApp(
            appName = matchedApp,
            query = cleanedQuery,
            rawText = rawText
        )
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

    private fun findKnownApp(text: String): String? {
        for ((alias, canonical) in knownAppAliases) {
            if (text.contains(alias, ignoreCase = true)) {
                return canonical
            }
        }
        return null
    }

    private fun cleanTargetName(rawTarget: String): String {
        val known = findKnownApp(rawTarget)
        if (known != null) return known

        return rawTarget
            .replace(fillerWordsRegex, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
