package com.sanamsajid.ai.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.sanamsajid.ai.apps.GlobalControlBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SanamAccessibilityService : AccessibilityService(), GlobalControlBridge {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // فی الحال صرف گلوبل کنٹرول اور اسٹیٹس ٹریکنگ کے لیے ہلکا رکھا گیا ہے تاکہ 4GB RAM پر بوجھ نہ پڑے
    }

    override fun onInterrupt() {
        // سروس میں وقفے کے دوران محفوظ حالت
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        super.onDestroy()
    }

    override fun isServiceConnected(): Boolean {
        return instance === this && _isConnected.value
    }

    override fun performGlobalBack(): Boolean {
        return try {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } catch (_: Exception) {
            false
        }
    }

    override fun performGlobalHome(): Boolean {
        return try {
            performGlobalAction(GLOBAL_ACTION_HOME)
        } catch (_: Exception) {
            false
        }
    }

    override fun performGlobalRecents(): Boolean {
        return try {
            performGlobalAction(GLOBAL_ACTION_RECENTS)
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        @Volatile
        var instance: SanamAccessibilityService? = null
            private set
    }
}
