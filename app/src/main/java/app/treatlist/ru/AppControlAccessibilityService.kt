package app.treatlist.ru

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

class AppControlAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var activePackage: String? = null
    private var lastTickElapsedRealtime = 0L
    private var receiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    stopTimer(clearActive = false)
                }
                Intent.ACTION_SCREEN_ON -> {
                    // Ждём подтверждения активного приложения от AccessibilityService.
                }
            }
        }
    }

    private val timer = object : Runnable {
        override fun run() {
            val packageName = activePackage ?: return

            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!powerManager.isInteractive) {
                stopTimer(clearActive = true)
                return
            }

            val now = SystemClock.elapsedRealtime()
            val elapsed = (now - lastTickElapsedRealtime).coerceAtLeast(0L)
            lastTickElapsedRealtime = now

            val remaining = AppAccessStore.consumeTime(this@AppControlAccessibilityService, packageName, elapsed)

            if (remaining <= 0L) {
                stopTimer(clearActive = true)
                launchBlocker(packageName)
                return
            }

            handler.postDelayed(this, 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(screenReceiver, filter)
        }
        receiverRegistered = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val packageName = event.packageName?.toString() ?: return
        val prefs = getSharedPreferences("workshop_app_control", MODE_PRIVATE)
        val selectedPackages = prefs.getStringSet("selected_packages", emptySet()).orEmpty()

        if (packageName !in selectedPackages) {
            stopTimer(clearActive = true)
            return
        }

        prefs.edit()
            .putString("foreground_package", packageName)
            .putLong("foreground_event_at", System.currentTimeMillis())
            .apply()

        if (activePackage == packageName) {
            if (lastTickElapsedRealtime == 0L) {
                val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (powerManager.isInteractive) {
                    lastTickElapsedRealtime = SystemClock.elapsedRealtime()
                    handler.postDelayed(timer, 1000L)
                }
            }
            return
        }

        stopTimer(clearActive = true)

        val group = AppAccessStore.getGroupForPackage(this, packageName)
        if (group == null) {
            launchBlocker(packageName)
            return
        }

        activePackage = packageName
        lastTickElapsedRealtime = SystemClock.elapsedRealtime()
        handler.postDelayed(timer, 1000L)
    }

    private fun stopTimer(clearActive: Boolean) {
        handler.removeCallbacks(timer)

        val packageName = activePackage
        val lastTick = lastTickElapsedRealtime
        if (packageName != null && lastTick > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - lastTick).coerceAtLeast(0L)
            if (elapsed > 0L) {
                AppAccessStore.consumeTime(this, packageName, elapsed)
            }
        }

        lastTickElapsedRealtime = 0L
        if (clearActive) activePackage = null
    }

    private fun launchBlocker(packageName: String) {
        val prefs = getSharedPreferences("workshop_app_control", MODE_PRIVATE)
        if (prefs.getBoolean("blocker_launch_pending", false)) return

        prefs.edit().putBoolean("blocker_launch_pending", true).apply()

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

    override fun onInterrupt() {
        stopTimer(clearActive = true)
    }

    override fun onDestroy() {
        stopTimer(clearActive = true)
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        super.onDestroy()
    }
}
