package dev.curfew.block

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import dev.curfew.core.ActiveLock
import dev.curfew.core.AppState
import dev.curfew.core.Clock
import dev.curfew.core.Domains
import dev.curfew.core.Event
import dev.curfew.core.EventType
import dev.curfew.core.TrustedTime
import dev.curfew.curfew
import dev.curfew.ui.formatTime
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.time.Duration

/**
 * The enforcement core. Wakes when the foreground window changes, at lock boundaries (alarm) and
 * on clock changes, and covers blocked apps, websites and protective Settings pages.
 *
 * Window-content events are only subscribed to while Chrome or Settings is in front during a lock,
 * so the rest of the time each app switch costs one event and a set lookup. No polling.
 */
class BlockerService : AccessibilityService() {

    private val scope = MainScope()
    private val handler = Handler(Looper.getMainLooper())
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }
    private val repository get() = curfew.stateRepository
    private val settingsGuard by lazy { SettingsGuard(this) }

    // A listener alarm lives and dies with this process. Whenever the system restarts the
    // service, onServiceConnected plans the next boundary again.
    private val onBoundary = AlarmManager.OnAlarmListener { recheck() }

    private val onClockChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            logManualClockChange(intent.action)
            recheck()
        }
    }

    /** The last blocked target and when, so one attempt shown twice (a Chrome page re-check) counts once. */
    private var lastBlocked: Pair<String, Long>? = null

    /** Last app the user was looking at, so a boundary or clock change can block an app that's already open. */
    private var foregroundPackage: String? = null

    private var watchingContent = false
    private val contentCheck = Runnable { enforce() }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(
            onClockChanged,
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
            RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onServiceConnected() {
        ProtectionNotice.hide(this)
        // The system can restart the service (or bank mode end) while an app is already open: find
        // out which. The window list can still be empty this early, so look again shortly after.
        resolveForeground.run()
        RESOLVE_RETRIES_MILLIS.forEach { handler.postDelayed(resolveForeground, it) }
        scope.launch {
            // Runs once the state has loaded, and again whenever it changes.
            repository.state.filterNotNull().collect { recheck() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val window = windows.firstOrNull { it.id == event.windowId }
                when {
                    // Not listed yet (mid-transition), or an overlay that never is: look again shortly.
                    window == null -> {
                        handler.removeCallbacks(resolveForeground)
                        handler.postDelayed(resolveForeground, 200)
                    }
                    window.type == AccessibilityWindowInfo.TYPE_APPLICATION -> setForeground(pkg)
                    // Keyboard, shade, system overlays: drawn over the app, not replacing it.
                    else -> Unit
                }
            }
            // Pages change inside Chrome and Settings without a new window: re-check at most
            // every 300 ms, and always once after a burst of changes settles.
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (pkg == foregroundPackage && !handler.hasCallbacks(contentCheck)) {
                    handler.postDelayed(contentCheck, 300)
                }
            }
        }
    }

    /** Called at every lock boundary, on clock changes and when the state changes. */
    private fun recheck() {
        val stored = repository.state.value ?: return
        val clock = TrustedTime.clock(this)
        val state = stored.settled(clock).refrozen(clock)
        if (state != stored) {
            // Recomputed on the latest state inside the transaction; the resulting state change
            // calls back into recheck(), which then finds nothing left to do.
            repository.update { it.settled(clock).refrozen(clock) }
        }
        enforce()
        scheduleNextBoundary(state, clock)
    }

    private fun enforce() {
        val pkg = foregroundPackage ?: return watchContent(false)
        val state = repository.state.value ?: return
        val inChrome = pkg in ChromeGuard.packages
        val inSettings = pkg == SettingsGuard.SETTINGS_PACKAGE
        // Most app switches are to apps nothing cares about: skip the clock lookup (a binder call).
        if (!inChrome && !inSettings && !state.mentionsApp(pkg)) return watchContent(false)

        val clock = TrustedTime.clock(this)
        // Emergency unlocks open apps and sites, but the Settings pages that would switch Curfew
        // off stay guarded for as long as the scheduled lock lasts.
        val locks = state.activeLocks(clock)
        val scheduled = state.scheduledLocks(clock)
        watchContent((inChrome && locks.any { it.group.domains.isNotEmpty() }) || (inSettings && scheduled.isNotEmpty()))

        // With several matching groups, show the one that unlocks last.
        locks.filter { pkg in it.group.apps }.maxByOrNull { it.until }?.let { return block(it, EventType.BLOCKED_APP, pkg) }
        if (inChrome && locks.isNotEmpty()) {
            val host = rootInActiveWindow?.let { ChromeGuard.currentHost(it, pkg) } ?: return
            val lock = locks.filter { l -> l.group.domains.any { Domains.matches(host, it) } }
                .maxByOrNull { it.until } ?: return
            // Leave the page first, so returning to Chrome doesn't land straight back on it.
            performGlobalAction(GLOBAL_ACTION_BACK)
            block(lock, EventType.BLOCKED_SITE, host)
        } else if (inSettings && scheduled.isNotEmpty() && rootInActiveWindow?.let(settingsGuard::isProtectedPage) == true) {
            // Back first, so reopening Settings doesn't land on the same page and bounce again.
            performGlobalAction(GLOBAL_ACTION_BACK)
            performGlobalAction(GLOBAL_ACTION_HOME)
            val until = scheduled.maxOf { it.until }
            Toast.makeText(this, "This settings page is locked until ${formatTime(until)}", Toast.LENGTH_LONG).show()
            log(EventType.SETTINGS_PAGE_BLOCKED, null, "settings")
        }
    }

    private fun block(lock: ActiveLock, type: EventType, target: String) {
        val now = SystemClock.elapsedRealtime()
        val last = lastBlocked
        if (last == null || last.first != target || now - last.second > DEDUPE_MILLIS) log(type, lock.group.id, target)
        lastBlocked = target to now
        BlockActivity.show(this, lock.group.id, lock.group.name, lock.until)
    }

    private fun log(type: EventType, groupId: String?, target: String?) =
        curfew.eventLog.record(Event(TrustedTime.now(), type, groupId, target))

    /**
     * A clock or time-zone change made by hand during a lock is a tamper event (§7). Automatic
     * updates (network time, travelling with automatic time zone) are not.
     */
    private fun logManualClockChange(action: String?) {
        val state = repository.state.value ?: return
        val (type, automatic) = when (action) {
            Intent.ACTION_TIME_CHANGED -> EventType.CLOCK_CHANGED to Settings.Global.AUTO_TIME
            Intent.ACTION_TIMEZONE_CHANGED -> EventType.TIME_ZONE_CHANGED to Settings.Global.AUTO_TIME_ZONE
            else -> return
        }
        if (Settings.Global.getInt(contentResolver, automatic, 1) == 1) return
        if (state.scheduledLocks(TrustedTime.clock(this)).isEmpty()) return
        log(type, null, null)
    }

    /** Called when the service is switched off: by the user in Accessibility settings, or by bank mode. */
    override fun onUnbind(intent: Intent?): Boolean {
        val bank = repository.state.value?.bank
        if (bank == null || !bank.isLive(TrustedTime.clock(this))) {
            log(EventType.BLOCKING_SWITCHED_OFF, null, null)
            ProtectionNotice.show(this)
        }
        return super.onUnbind(intent)
    }

    /** Subscribes to window-content events only while they're needed. */
    private fun watchContent(on: Boolean) {
        if (on == watchingContent) return
        watchingContent = on
        if (!on) handler.removeCallbacks(contentCheck)
        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                (if (on) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED else 0)
        }
    }

    private fun scheduleNextBoundary(state: AppState, clock: Clock) {
        val next = state.nextBoundary(clock)
        if (next == null) {
            alarms.cancel(onBoundary)
            return
        }
        // Counted in elapsed time from the trusted "now", so the phone's wall clock plays no part.
        // Not a _WAKEUP alarm: with the screen off nobody is using a blocked app, and the alarm
        // fires as soon as the phone wakes anyway. Setting it again replaces the previous one.
        alarms.setExact(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + Duration.between(clock.now, next).toMillis(),
            "curfew:boundary",
            onBoundary,
            null,
        )
    }

    /**
     * The foreground app is the topmost app window (the list is ordered top first). Overlays such
     * as the keyboard, the shade or Android System Intelligence's suggestions don't count. Curfew's
     * own screens do: while one is in front, nothing else needs blocking.
     */
    private val resolveForeground = Runnable {
        windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?.root?.packageName?.toString()
            ?.let(::setForeground)
    }

    private fun setForeground(pkg: String) {
        if (pkg != foregroundPackage) handler.removeCallbacks(contentCheck)
        foregroundPackage = pkg
        enforce()
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        scope.cancel()
        handler.removeCallbacks(contentCheck)
        handler.removeCallbacks(resolveForeground)
        alarms.cancel(onBoundary)
        unregisterReceiver(onClockChanged)
        super.onDestroy()
    }

    companion object {
        private const val DEDUPE_MILLIS = 3_000L
        private val RESOLVE_RETRIES_MILLIS = listOf(500L, 2_000L)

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
