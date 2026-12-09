package com.sanamsajid.ai.apps

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import com.sanamsajid.ai.MainActivity

data class CommandExecutionResult(
    val success: Boolean,
    val spokenReply: String,
    val requestStopAssistant: Boolean = false
)

interface GlobalControlBridge {
    fun isServiceConnected(): Boolean
    fun performGlobalBack(): Boolean
    fun performGlobalHome(): Boolean
    fun performGlobalRecents(): Boolean
}

class AppController(
    context: Context,
    private val globalControlBridge: GlobalControlBridge? = null
) {

    private val appContext = context.applicationContext
    private val packageManager: PackageManager = appContext.packageManager

    // موجودہ اسکرین یا آخری کھولی گئی ایپ کا ریکارڈ
    private var currentContextLabel: String = "Sanam"
    private var lastOpenedPackage: String? = null

    private val knownPackages: Map<String, List<String>> = mapOf(
        "youtube" to listOf("com.google.android.youtube"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "chrome" to listOf("com.android.chrome"),
        "google" to listOf("com.google.android.googlequicksearchbox"),
        "gmail" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "google maps" to listOf("com.google.android.apps.maps"),
        "instagram" to listOf("com.instagram.android"),
        "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
        "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "telegram" to listOf("org.telegram.messenger"),
        "messages" to listOf("com.google.android.apps.messaging", "com.samsung.android.messaging"),
        "gallery" to listOf("com.google.android.apps.photos", "com.sec.android.gallery3d"),
        "photos" to listOf("com.google.android.apps.photos", "com.sec.android.gallery3d"),
        "calculator" to listOf("com.google.android.calculator", "com.sec.android.app.popupcalculator"),
        "clock" to listOf("com.google.android.deskclock", "com.sec.android.app.clockpackage"),
        "files" to listOf("com.google.android.documentsui", "com.sec.android.app.myfiles"),
        "play store" to listOf("com.android.vending")
    )

    private val urduOrAliasMap: Map<String, String> = mapOf(
        "یوٹیوب" to "youtube",
        "یو ٹیوب" to "youtube",
        "واٹس ایپ" to "whatsapp",
        "واٹسپ" to "whatsapp",
        "کروم" to "chrome",
        "گوگل" to "google",
        "جی میل" to "gmail",
        "میپس" to "maps",
        "انسٹاگرام" to "instagram",
        "فیس بک" to "facebook",
        "ٹک ٹاک" to "tiktok",
        "ٹیلیگرام" to "telegram",
        "گیلری" to "gallery",
        "فوٹوز" to "photos",
        "کیلکولیٹر" to "calculator",
        "الارم" to "clock",
        "فائلز" to "files",
        "پلے سٹور" to "play store",
        "کیمرہ" to "camera"
    )

    fun getCurrentContextLabel(): String = currentContextLabel

    fun execute(command: ParsedCommand): CommandExecutionResult? {
        return when (command) {
            is ParsedCommand.OpenApp -> openAppByName(command.appName)
            is ParsedCommand.SearchInApp -> searchInsideApp(command.appName, command.query)
            is ParsedCommand.DeviceAction -> openDeviceAction(command.actionType, command.label)
            is ParsedCommand.GlobalAction -> handleGlobalAction(command.actionType, command.rawText)
            is ParsedCommand.GeneralQuery -> null
        }
    }

    private fun normalizeName(input: String): String {
        val mapped = urduOrAliasMap[input.trim().lowercase()] ?: input.trim().lowercase()
        return mapped
            .replace("-", " ")
            .replace(Regex("[^a-z0-9\\s\\u0600-\\u06FF]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun openAppByName(rawAppName: String): CommandExecutionResult {
        val query = normalizeName(rawAppName)
        if (query.isEmpty()) {
            return CommandExecutionResult(
                success = false,
                spokenReply = "Mere Sajid, kis app ko kholna hai, yeh wazeh nahi hua."
            )
        }

        if (query == "camera") {
            return openDeviceAction(DeviceActionType.CAMERA, "Camera")
        }

        knownPackages[query]?.forEach { pkg ->
            if (launchPackage(pkg)) {
                currentContextLabel = query
                lastOpenedPackage = pkg
                return CommandExecutionResult(
                    success = true,
                    spokenReply = "Mere Sajid, $rawAppName khol rahi hoon."
                )
            }
        }

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveInfos = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(
                    mainIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(mainIntent, 0)
            }
        } catch (_: Exception) {
            emptyList()
        }

        val matchedApp = resolveInfos.firstOrNull { info ->
            val label = normalizeName(info.loadLabel(packageManager)?.toString().orEmpty())
            val pkgName = info.activityInfo?.packageName?.lowercase().orEmpty()
            label == query ||
                label.contains(query) ||
                (query.contains(label) && label.length >= 3) ||
                pkgName.contains(query.replace(" ", ""))
        }

        if (matchedApp != null) {
            val pkgName = matchedApp.activityInfo.packageName
            val displayLabel = matchedApp.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                .ifEmpty { rawAppName }
            if (launchPackage(pkgName)) {
                currentContextLabel = displayLabel
                lastOpenedPackage = pkgName
                return CommandExecutionResult(
                    success = true,
                    spokenReply = "Mere Sajid, $displayLabel khol rahi hoon."
                )
            }
        }

        return CommandExecutionResult(
            success = false,
            spokenReply = "Mere Sajid, $rawAppName is phone mein nahi mili ya kholne mein masla aaya."
        )
    }

    private fun searchInsideApp(rawAppName: String, query: String): CommandExecutionResult {
        val cleanQuery = query.trim()
        val appKey = normalizeName(rawAppName)

        if (cleanQuery.isEmpty()) {
            return CommandExecutionResult(
                success = false,
                spokenReply = "Mere Sajid, $rawAppName mein kya search karna hai?"
            )
        }

        return when (appKey) {
            "youtube" -> {
                val ytIntent = Intent(Intent.ACTION_SEARCH).apply {
                    setPackage("com.google.android.youtube")
                    putExtra(SearchManager.QUERY, cleanQuery)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (tryStartActivity(ytIntent)) {
                    currentContextLabel = "youtube"
                    CommandExecutionResult(true, "Mere Sajid, YouTube par $cleanQuery search kar rahi hoon.")
                } else {
                    val webIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(cleanQuery)}")
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    if (tryStartActivity(webIntent)) {
                        currentContextLabel = "youtube"
                        CommandExecutionResult(true, "Mere Sajid, YouTube par $cleanQuery dikha rahi hoon.")
                    } else {
                        CommandExecutionResult(false, "Mere Sajid, YouTube search kholne mein masla aaya.")
                    }
                }
            }

            "play store" -> {
                val storeIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://search?q=${Uri.encode(cleanQuery)}&c=apps")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                if (tryStartActivity(storeIntent)) {
                    currentContextLabel = "play store"
                    CommandExecutionResult(true, "Mere Sajid, Play Store par $cleanQuery dhoond rahi hoon.")
                } else {
                    val webStore = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/search?q=${Uri.encode(cleanQuery)}&c=apps")
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    tryStartActivity(webStore)
                    currentContextLabel = "play store"
                    CommandExecutionResult(true, "Mere Sajid, Play Store par $cleanQuery search kar rahi hoon.")
                }
            }

            "maps", "google maps" -> {
                val mapIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("geo:0,0?q=${Uri.encode(cleanQuery)}")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                if (tryStartActivity(mapIntent)) {
                    currentContextLabel = "maps"
                    CommandExecutionResult(true, "Mere Sajid, Maps par $cleanQuery dikha rahi hoon.")
                } else {
                    CommandExecutionResult(false, "Mere Sajid, Maps par $cleanQuery khol nahi saki.")
                }
            }

            else -> {
                val webSearch = Intent(Intent.ACTION_WEB_SEARCH).apply {
                    putExtra(SearchManager.QUERY, cleanQuery)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (tryStartActivity(webSearch)) {
                    currentContextLabel = appKey.ifEmpty { "search" }
                    CommandExecutionResult(true, "Mere Sajid, $rawAppName par $cleanQuery search kar rahi hoon.")
                } else {
                    val fallbackBrowser = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=${Uri.encode(cleanQuery)}")
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    if (tryStartActivity(fallbackBrowser)) {
                        currentContextLabel = "browser"
                        CommandExecutionResult(true, "Mere Sajid, $cleanQuery search kar rahi hoon.")
                    } else {
                        CommandExecutionResult(false, "Mere Sajid, search kholne mein masla aaya.")
                    }
                }
            }
        }
    }

    private fun handleGlobalAction(actionType: GlobalControlType, rawText: String): CommandExecutionResult {
        val wantsSelfClose = Regex(
            pattern = "(?:\\b(?:khud band|band ho jao|chup raho|khamosh raho|stop sanam|close sanam)\\b|خود بند ہو جاؤ|بند ہو جاؤ|خاموش رہو)",
            option = RegexOption.IGNORE_CASE
        ).containsMatchIn(rawText.lowercase())

        if (wantsSelfClose) {
            return CommandExecutionResult(
                success = true,
                spokenReply = "Mere Sajid, main ab khamosh ho rahi hoon.",
                requestStopAssistant = true
            )
        }

        return when (actionType) {
            GlobalControlType.RETURN_TO_SANAM -> {
                val intent = Intent(appContext, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                if (tryStartActivity(intent)) {
                    currentContextLabel = "Sanam"
                    CommandExecutionResult(true, "Mere Sajid, main apni screen par wapas aa gayi hoon.")
                } else {
                    CommandExecutionResult(false, "Mere Sajid, apni screen par wapas aane mein masla aaya.")
                }
            }

            GlobalControlType.HOME -> {
                if (globalControlBridge?.isServiceConnected() == true && globalControlBridge.performGlobalHome()) {
                    currentContextLabel = "Home"
                    CommandExecutionResult(true, "Mere Sajid, home screen par ja rahi hoon.")
                } else {
                    val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (tryStartActivity(homeIntent)) {
                        currentContextLabel = "Home"
                        CommandExecutionResult(true, "Mere Sajid, home screen par ja rahi hoon.")
                    } else {
                        CommandExecutionResult(false, "Mere Sajid, home screen kholne mein masla aaya.")
                    }
                }
            }

            GlobalControlType.BACK -> {
                if (globalControlBridge?.isServiceConnected() == true && globalControlBridge.performGlobalBack()) {
                    CommandExecutionResult(true, "Mere Sajid, $currentContextLabel se peeche ja rahi hoon.")
                } else {
                    CommandExecutionResult(
                        success = false,
                        spokenReply = "Mere Sajid, peeche jaane ke liye Accessibility Service on hona zaroori hai."
                    )
                }
            }

            GlobalControlType.CLOSE_CURRENT -> {
                if (globalControlBridge?.isServiceConnected() == true && globalControlBridge.performGlobalBack()) {
                    val closedLabel = currentContextLabel
                    currentContextLabel = "Sanam"
                    CommandExecutionResult(true, "Mere Sajid, $closedLabel band kar rahi hoon.")
                } else {
                    CommandExecutionResult(
                        success = false,
                        spokenReply = "Mere Sajid, band karne ke liye Accessibility Service on hona zaroori hai."
                    )
                }
            }

            GlobalControlType.RECENTS -> {
                if (globalControlBridge?.isServiceConnected() == true && globalControlBridge.performGlobalRecents()) {
                    CommandExecutionResult(true, "Mere Sajid, recent apps dikha rahi hoon.")
                } else {
                    CommandExecutionResult(
                        success = false,
                        spokenReply = "Mere Sajid, recent apps ke liye Accessibility Service on kar lein."
                    )
                }
            }
        }
    }

    private fun launchPackage(packageName: String): Boolean {
        return try {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return false
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(launchIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun openDeviceAction(actionType: DeviceActionType, label: String): CommandExecutionResult {
        val intent = when (actionType) {
            DeviceActionType.SETTINGS -> Intent(Settings.ACTION_SETTINGS)
            DeviceActionType.WIFI_SETTINGS -> Intent(Settings.ACTION_WIFI_SETTINGS)
            DeviceActionType.BLUETOOTH_SETTINGS -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            DeviceActionType.DISPLAY_SETTINGS -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            DeviceActionType.SOUND_SETTINGS -> Intent(Settings.ACTION_SOUND_SETTINGS)
            DeviceActionType.BATTERY_SETTINGS -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            DeviceActionType.CAMERA -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            DeviceActionType.ALARM -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            DeviceActionType.DIAL_PAD -> Intent(Intent.ACTION_DIAL).apply {
                data = Uri.parse("tel:")
            }
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            appContext.startActivity(intent)
            currentContextLabel = label
            CommandExecutionResult(
                success = true,
                spokenReply = "Mere Sajid, $label khol rahi hoon."
            )
        } catch (_: ActivityNotFoundException) {
            CommandExecutionResult(
                success = false,
                spokenReply = "Mere Sajid, $label is device par dastiyab nahi hai."
            )
        } catch (_: Exception) {
            CommandExecutionResult(
                success = false,
                spokenReply = "Mere Sajid, $label kholne mein masla aaya."
            )
        }
    }

    private fun tryStartActivity(intent: Intent): Boolean {
        return try {
            appContext.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
