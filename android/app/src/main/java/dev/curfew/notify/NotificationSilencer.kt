package dev.curfew.notify

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.curfew.core.TrustedTime
import dev.curfew.curfew
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.time.Duration

/**
 * Notification silencing (§5.5): while a group is locked, its apps' notifications are snoozed
 * until the lock ends, so they come back afterwards instead of being lost. Ongoing notifications
 * (music, calls, navigation) are left alone.
 *
 * Sweeps the notification shade when the state changes and at every lock boundary, so a lock
 * that starts with notifications already showing silences them too.
 */
class NotificationSilencer : NotificationListenerService() {

    private val scope = MainScope()
    private var watch: Job? = null
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }
    private val repository get() = curfew.stateRepository
    private val onBoundary = AlarmManager.OnAlarmListener { sweep() }

    override fun onListenerConnected() {
        watch?.cancel()
        watch = scope.launch { repository.state.filterNotNull().collect { sweep() } }
    }

    override fun onListenerDisconnected() {
        watch?.cancel()
        alarms.cancel(onBoundary)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = silence(listOf(sbn))

    private fun sweep() {
        silence(activeNotifications?.toList().orEmpty())
        val state = repository.state.value ?: return
        val clock = TrustedTime.clock(this)
        val next = state.nextBoundary(clock) ?: return alarms.cancel(onBoundary)
        alarms.setExact(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + Duration.between(clock.now, next).toMillis(),
            "curfew:silencer",
            onBoundary,
            null,
        )
    }

    private fun silence(notifications: List<StatusBarNotification>) {
        val state = repository.state.value ?: return
        // Most notifications come from apps in no group: skip the clock lookup for them.
        val candidates = notifications.filter { !it.isOngoing && state.mentionsApp(it.packageName) }
        if (candidates.isEmpty()) return
        val clock = TrustedTime.clock(this)
        if (!state.effective(clock).silenceNotifications) return
        val locks = state.activeLocks(clock)
        for (sbn in candidates) {
            val lock = locks.filter { sbn.packageName in it.group.apps }.maxByOrNull { it.until } ?: continue
            snoozeNotification(sbn.key, Duration.between(clock.now, lock.until).toMillis())
        }
    }

    override fun onDestroy() {
        scope.cancel()
        alarms.cancel(onBoundary)
        super.onDestroy()
    }

    companion object {
        fun component(context: Context) = ComponentName(context, NotificationSilencer::class.java)

        fun isEnabled(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))
    }
}
