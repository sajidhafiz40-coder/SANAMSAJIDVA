package com.sanamsajid.ai.apps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings

data class CommandExecutionResult(
    val success: Boolean,
    val spokenReply: String
)

class AppController(context: Context) {

    private val appContext = context.applicationContext
    private val packageManager: PackageManager = appContext.packageManager

    fun execute(command: ParsedCommand): CommandExecutionResult? {
        return when (command) {
            is ParsedCommand.OpenApp -> openAppByName(command.appName)
            is ParsedCommand.DeviceAction -> openDeviceAction(command.actionType, command.label)
            is ParsedCommand.GeneralQuery -> null
        }
    }

    private fun openAppByName(rawAppName: String): CommandExecutionResult {
        val query = rawAppName.trim().lowercase()
        if (query.isEmpty()) {
            return CommandExecutionResult(
                success = false,
                spokenReply = "Kis app ko kholna hai, yeh samajh nahi aaya."
            )
        }

        // عام ایپس کے لیے تیز اور براہِ راست پیکج میپ
        val knownPackages = mapOf(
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

        // 1. پہلے معروف پیکج ناموں سے تلاش
        knownPackages[query]?.forEach { pkg ->
            if (launchPackage(pkg, rawAppName)) {
                return CommandExecutionResult(
                    success = true,
                    spokenReply = "$rawAppName khol rahi hoon."
                )
            }
        }

        // 2. پھر فون میں انسٹال شدہ لانچ ایبل ایپس کے نام سے تلاش
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveInfos = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(
                    mainIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(mainIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        } catch (_: Exception) {
            emptyList()
        }

        val matchedApp = resolveInfos.firstOrNull { info ->
            val label = info.loadLabel(packageManager)?.toString()?.trim()?.lowercase().orEmpty()
            val pkgName = info.activityInfo?.packageName?.lowercase().orEmpty()
            label == query || label.contains(query) || pkgName.contains(query)
        }

        if (matchedApp != null) {
            val pkgName = matchedApp.activityInfo.packageName
            val displayLabel = matchedApp.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                .ifEmpty { rawAppName }
            if (launchPackage(pkgName, displayLabel)) {
                return CommandExecutionResult(
                    success = true,
                    spokenReply = "$displayLabel khol rahi hoon."
                )
            }
        }

        return CommandExecutionResult(
            success = false,
            spokenReply = "$rawAppName is phone mein nahi mili ya kholne mein masla aaya."
        )
    }

    private fun launchPackage(packageName: String, displayName: String): Boolean {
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
            CommandExecutionResult(
                success = true,
                spokenReply = "$label khol rahi hoon."
            )
        } catch (_: ActivityNotFoundException) {
            CommandExecutionResult(
                success = false,
                spokenReply = "$label is device par dastiyab nahi hai."
            )
        } catch (_: Exception) {
            CommandExecutionResult(
                success = false,
                spokenReply = "$label kholne mein masla aaya."
            )
        }
    }
}
