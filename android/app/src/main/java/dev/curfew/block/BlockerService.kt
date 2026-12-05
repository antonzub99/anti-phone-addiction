package dev.curfew.block

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import dev.curfew.core.TrustedTime
import dev.curfew.core.WindowEngine
import dev.curfew.curfew
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The enforcement core. Wakes only when the foreground window changes (and at window boundaries,
 * via an alarm), checks the app against the lock windows, and covers it with [BlockActivity].
 * No polling, no foreground service.
 */
class BlockerService : AccessibilityService() {

    private val scope = MainScope()
    private val config get() = curfew.configRepository.config.value

    /** Last app the user was looking at, so a boundary alarm can block an app that's already open. */
    private var foregroundPackage: String? = null

    override fun onServiceConnected() {
        instance = this
        scope.launch {
            // Re-plan whenever the schedule changes (also runs once with the loaded config).
            curfew.configRepository.config.collect { recheck() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (isOverlayPackage(pkg)) return
        foregroundPackage = pkg
        enforce(pkg)
    }

    /** Called at every lock boundary and on config changes. */
    fun recheck() {
        foregroundPackage?.let(::enforce)
        scheduleNextBoundary()
    }

    private fun enforce(pkg: String) {
        val lock = WindowEngine.lockFor(config, pkg, TrustedTime.now(), TrustedTime.zone()) ?: return
        BlockActivity.show(this, lock.group.name, lock.lockedUntil!!)
    }

    private fun scheduleNextBoundary() {
        val alarms = getSystemService(AlarmManager::class.java)
        val next = WindowEngine.nextBoundary(config, TrustedTime.now(), TrustedTime.zone())
        if (next == null) {
            alarms.cancel(boundaryIntent(this))
            return
        }
        // RTC (not RTC_WAKEUP): if the screen is off nobody is using a blocked app, so there's
        // no reason to wake the phone; the alarm fires as soon as it wakes up anyway.
        // Network time and the system clock can differ slightly; aim a second late, never early.
        val skew = TrustedTime.now().toEpochMilli() - System.currentTimeMillis()
        alarms.setExact(AlarmManager.RTC, next.toEpochMilli() - skew + 1_000, boundaryIntent(this))
    }

    /** Windows that sit on top of an app without replacing it: shade, keyboard, ourselves. */
    private fun isOverlayPackage(pkg: String): Boolean =
        pkg == packageName || pkg == "com.android.systemui" || pkg == currentKeyboardPackage()

    private fun currentKeyboardPackage(): String? =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let { ComponentName.unflattenFromString(it)?.packageName }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        scope.cancel()
        getSystemService(AlarmManager::class.java).cancel(boundaryIntent(this))
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: BlockerService? = null
            private set

        private fun boundaryIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, BoundaryReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** Whether the user has switched the blocker on in Accessibility settings. */
        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, BlockerService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
