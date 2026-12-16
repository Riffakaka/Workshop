package app.treatlist.ru

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

class AppControlAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var activePackage: String? = null
    private var usageForegroundPackage: String? = null
    private var lastTickElapsedRealtime = 0L
    private var lastUsageQueryTime = 0L
    private var receiverRegistered = false
    private var minuteWarningShown = false
    private var tenSecondWarningShown = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> stopTimer(clearActive = true)
                Intent.ACTION_SCREEN_ON -> {
                    // Не возобновляем списание, пока не проверим блокировку экрана
                    // и последние события UsageStats.
                    lastUsageQueryTime = minOf(
                        if (lastUsageQueryTime == 0L) System.currentTimeMillis() else lastUsageQueryTime,
                        System.currentTimeMillis() - 60_000L
                    )
                    handler.removeCallbacks(foregroundWatchdog)
                    handler.post(foregroundWatchdog)
                }
            }
        }
    }

    private val foregroundWatchdog = object : Runnable {
        override fun run() {
            if (hasUsageAccess()) {
                refreshUsageForeground()

                val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
                val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                val canCountTime = powerManager.isInteractive && !keyguardManager.isKeyguardLocked
                val packageToTrack = if (canCountTime) usageForegroundPackage else null

                setForegroundPackage(packageToTrack)
            } else {
                // Без Usage Access не пытаемся угадывать активное приложение
                // по Accessibility-событиям: это может приводить к неверному списанию.
                setForegroundPackage(null)
            }

            handler.postDelayed(this, 1000L)
        }
    }

    private val timer = object : Runnable {
        override fun run() {
            val packageName = activePackage ?: return
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

            if (!powerManager.isInteractive ||
                keyguardManager.isKeyguardLocked ||
                usageForegroundPackage != packageName
            ) {
                stopTimer(clearActive = true)
                return
            }

            val now = SystemClock.elapsedRealtime()
            val elapsed = (now - lastTickElapsedRealtime).coerceAtLeast(0L)
            lastTickElapsedRealtime = now

            val remaining = AppAccessStore.consumeTime(
                this@AppControlAccessibilityService,
                packageName,
                elapsed
            )

            if (remaining <= 0L) {
                stopTimer(clearActive = true)
                launchBlocker(packageName)
                return
            }

            if (remaining <= 60_000L && !minuteWarningShown) {
                minuteWarningShown = true
                showWarning(packageName, "До окончания доступа осталось около минуты.")
            }
            if (remaining <= 10_000L && !tenSecondWarningShown) {
                tenSecondWarningShown = true
                showWarning(packageName, "Доступ закончится через несколько секунд.")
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

        // Восстанавливаем состояние по журналу событий, а не по последнему
        // Accessibility-событию, которое могло относиться к системному окну.
        lastUsageQueryTime = System.currentTimeMillis() - 24L * 60L * 60L * 1000L

        // Восстанавливаем блокировку после возможного перезапуска процесса.
        getSharedPreferences("workshop_app_control", MODE_PRIVATE)
            .edit()
            .putBoolean("blocker_launch_pending", false)
            .remove("blocker_launch_pending_at")
            .apply()

        handler.post(foregroundWatchdog)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Accessibility здесь используется как механизм запуска службы.
        // Источник истины о переднем плане — UsageStats, поскольку он сообщает
        // и о переходе приложения в фон (ACTIVITY_PAUSED / MOVE_TO_BACKGROUND).
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Ничего не списываем по этому событию.
        }
    }

    override fun onInterrupt() {
        stopTimer(clearActive = true)
    }

    private fun setForegroundPackage(packageName: String?) {
        val prefs = getSharedPreferences("workshop_app_control", MODE_PRIVATE)
        val selectedPackages = prefs.getStringSet("selected_packages", emptySet()).orEmpty()
        val selectedForeground = packageName?.takeIf { it in selectedPackages }

        prefs.edit()
            .putString("foreground_package", selectedForeground.orEmpty())
            .putLong("foreground_event_at", System.currentTimeMillis())
            .apply()

        if (selectedForeground == activePackage) return

        stopTimer(clearActive = true)

        if (selectedForeground == null) return

        val group = AppAccessStore.getGroupForPackage(this, selectedForeground)
        if (group == null) {
            launchBlocker(selectedForeground)
            return
        }

        activePackage = selectedForeground
        minuteWarningShown = false
        tenSecondWarningShown = false
        lastTickElapsedRealtime = SystemClock.elapsedRealtime()
        handler.removeCallbacks(timer)
        handler.postDelayed(timer, 1000L)
    }

    private fun hasUsageAccess(): Boolean {
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    private fun refreshUsageForeground() {
        val now = System.currentTimeMillis()
        val begin = if (lastUsageQueryTime == 0L) {
            now - 24L * 60L * 60L * 1000L
        } else {
            (lastUsageQueryTime - 10_000L).coerceAtLeast(now - 24L * 60L * 60L * 1000L)
        }

        try {
            val manager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val events = manager.queryEvents(begin, now)
            val event = UsageEvents.Event()

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val eventPackage = event.packageName ?: continue
                val eventType = event.eventType

                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        eventType == UsageEvents.Event.ACTIVITY_RESUMED -> {
                        usageForegroundPackage = eventPackage
                    }

                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        (eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
                            eventType == UsageEvents.Event.ACTIVITY_STOPPED) -> {
                        if (usageForegroundPackage == eventPackage) {
                            usageForegroundPackage = null
                        }
                    }

                    eventType == UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                        usageForegroundPackage = eventPackage
                    }

                    eventType == UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                        if (usageForegroundPackage == eventPackage) {
                            usageForegroundPackage = null
                        }
                    }
                }
            }

            lastUsageQueryTime = now
        } catch (_: SecurityException) {
            lastUsageQueryTime = now
            usageForegroundPackage = null
        } catch (_: Exception) {
            lastUsageQueryTime = now
            usageForegroundPackage = null
        }
    }

    private fun showWarning(packageName: String, message: String) {
        val label = runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault("Приложение")
        Toast.makeText(this, "$label. $message", Toast.LENGTH_LONG).show()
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
            prefs.edit()
                .putBoolean("blocker_launch_pending", false)
                .remove("blocker_launch_pending_at")
                .apply()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(foregroundWatchdog)
        stopTimer(clearActive = true)
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        super.onDestroy()
    }
}
