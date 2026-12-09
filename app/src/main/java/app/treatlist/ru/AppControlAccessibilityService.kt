package app.treatlist.ru

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

class AppControlAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val packageName = event?.packageName?.toString() ?: return
        val prefs = getSharedPreferences("workshop_app_control", MODE_PRIVATE)
        val selectedPackages = prefs.getStringSet("selected_packages", emptySet()).orEmpty()

        prefs.edit()
            .putString(
                "foreground_package",
                if (packageName in selectedPackages) packageName else ""
            )
            .putLong("foreground_event_at", System.currentTimeMillis())
            .apply()
    }

    override fun onInterrupt() = Unit
}
