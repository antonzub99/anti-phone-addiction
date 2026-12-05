package dev.curfew.block

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import dev.curfew.core.Config
import dev.curfew.core.TrustedTime
import dev.curfew.core.WindowEngine
import dev.curfew.curfew
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.time.Duration

/**
 * The enforcement core. Wakes only when the foreground window changes (and at window boundaries,
 * via an alarm), checks the app against the lock windows, and covers it with [BlockActivity].
 * No polling, no foreground service.
 */
class BlockerService : AccessibilityService() {

    private val scope = MainScope()
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }

    // A listener alarm lives and dies with this process. Nothing is lost by that: whenever the
    // system restarts the service, onServiceConnected plans the next boundary again.
    private val onBoundary = AlarmManager.OnAlarmListener { recheck() }

    /** Null until the config has loaded; [onServiceConnected] re-checks as soon as it has. */
    private val config: Config? get() = curfew.configRepository.config.value

    /** Last app the user was looking at, so a boundary alarm can block an app that's already open. */
    private var foregroundPackage: String? = null

    override fun onServiceConnected() {
        scope.launch {
            // Runs once the config has loaded, and again whenever it changes.
            curfew.configRepository.config.filterNotNull().collect { recheck() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (isOverlayPackage(pkg)) return
        foregroundPackage = pkg
        enforce(pkg)
    }

    /** Called at every lock boundary and on config changes. */
    private fun recheck() {
        foregroundPackage?.let(::enforce)
        scheduleNextBoundary()
    }

    private fun enforce(pkg: String) {
        val config = config ?: return
        // Most app switches are to apps in no group: skip the clock lookup (a binder call) for them.
        if (config.groups.none { pkg in it.apps }) return
        val lock = WindowEngine.lockFor(config, pkg, TrustedTime.now(), TrustedTime.zone()) ?: return
        BlockActivity.show(this, lock.group.name, lock.lockedUntil ?: return)
    }

    private fun scheduleNextBoundary() {
        val config = config ?: return
        val now = TrustedTime.now()
        val next = WindowEngine.nextBoundary(config, now, TrustedTime.zone())
        if (next == null) {
            alarms.cancel(onBoundary)
            return
        }
        // Counted in elapsed time from the trusted "now", so the phone's wall clock plays no part.
        // Not a _WAKEUP alarm: if the screen is off nobody is using a blocked app, so there's no
        // reason to wake the phone; the alarm fires as soon as it wakes up anyway.
        // Setting it again replaces the previous one. If it ever fires early, recheck() finds the
        // same boundary still ahead and re-arms for the remainder.
        alarms.setExact(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + Duration.between(now, next).toMillis(),
            "curfew:boundary",
            onBoundary,
            null,
        )
    }

    /** Windows that sit on top of an app without replacing it: shade, keyboard, ourselves. */
    private fun isOverlayPackage(pkg: String): Boolean =
        pkg == packageName || pkg == "com.android.systemui" || pkg == currentKeyboardPackage()

    private fun currentKeyboardPackage(): String? =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let { ComponentName.unflattenFromString(it)?.packageName }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        scope.cancel()
        alarms.cancel(onBoundary)
        super.onDestroy()
    }

    companion object {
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
