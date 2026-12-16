package app.treatlist.ru

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

class AppControlAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val packageName = event.packageName?.toString() ?: return
        val prefs = getSharedPreferences("workshop_app_control", MODE_PRIVATE)
        val selectedPackages = prefs.getStringSet("selected_packages", emptySet()).orEmpty()

        if (packageName !in selectedPackages) return

        val pending = prefs.getBoolean("blocker_launch_pending", false)

        val editor = prefs.edit()
            .putString("foreground_package", packageName)
            .putLong("foreground_event_at", System.currentTimeMillis())

        if (pending) {
            editor.apply()
            return
        }

        editor.putBoolean("blocker_launch_pending", true).apply()

        val intent = Intent(this, AppControlBlockActivity::class.java).apply {
            putExtra(AppControlBlockActivity.EXTRA_BLOCKED_PACKAGE, packageName)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }

        try {
            startActivity(intent)
        } catch (_: Exception) {
            prefs.edit().putBoolean("blocker_launch_pending", false).apply()
        }
    }

    override fun onInterrupt() = Unit
}
