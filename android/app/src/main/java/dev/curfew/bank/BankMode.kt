package dev.curfew.bank

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import dev.curfew.R
import dev.curfew.block.BlockerService
import dev.curfew.block.ProtectionNotice
import dev.curfew.core.Event
import dev.curfew.core.EventType
import dev.curfew.core.TrustedTime
import dev.curfew.curfew
import dev.curfew.ui.MainActivity
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration

/**
 * Bank mode (§5.6). Some banking apps refuse to run while an accessibility service from outside
 * the Play Store is switched on. Bank mode switches Curfew's off for [LENGTH], then back on.
 *
 * Switching an accessibility service back on takes WRITE_SECURE_SETTINGS, which only adb can
 * grant (`make grant`). The end is an exact alarm to [Receiver], so it fires even if Curfew's
 * process is gone by then, and [Receiver] also ends bank mode after a reboot.
 */
object BankMode {
    val LENGTH: Duration = Duration.ofMinutes(5)

    private const val ACTION_END = "dev.curfew.action.END_BANK_MODE"
    private const val CHANNEL = "bank"
    private const val NOTIFICATION_ID = 2

    fun isAvailable(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Start and end never interleave, so a quick Start then "back on" can't leave blocking off. */
    private val mutex = Mutex()

    /** Switches blocking off for [LENGTH]. Recorded first, so the blocker doesn't log it as tampering. */
    fun start(context: Context) {
        val app = context.curfew
        app.scope.launch {
            mutex.withLock {
                val clock = TrustedTime.clock(context)
                app.stateRepository.updateNow { it.settled(clock).startBank(clock, LENGTH) }
                // onUnbind reads the shared state, which follows the file a moment later.
                app.stateRepository.state.first { it?.bank != null }
                context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + LENGTH.toMillis(),
                    endIntent(context),
                )
                try {
                    setBlocking(context, on = false)
                } catch (_: SecurityException) {
                    // The permission went away after the dialog checked it: nothing was switched off.
                    endLocked(context)
                    return@withLock
                }
                app.eventLog.record(Event(clock.now, EventType.BANK_MODE))
                showNotice(context, clock.now.plus(LENGTH).toEpochMilli())
            }
        }
    }

    /** Switches blocking back on. Safe to call more than once. */
    fun end(context: Context) {
        context.curfew.scope.launch { endNow(context) }
    }

    /**
     * Ends a bank mode whose time is up but that was never ended: the end alarm is lost if Curfew
     * is force-stopped (possible once device admin is removed). Runs whenever Curfew's process starts.
     */
    suspend fun endIfOverdue(context: Context) {
        val bank = context.curfew.stateRepository.state.filterNotNull().first().bank ?: return
        if (!bank.isLive(TrustedTime.clock(context))) endNow(context)
    }

    private suspend fun endNow(context: Context) = mutex.withLock { endLocked(context) }

    private suspend fun endLocked(context: Context) {
        val app = context.curfew
        try {
            setBlocking(context, on = true)
        } catch (_: SecurityException) {
            // The permission is gone (reinstalled without `make grant`): ask the user instead.
            ProtectionNotice.show(context)
        }
        context.getSystemService(AlarmManager::class.java).cancel(endIntent(context))
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        app.stateRepository.updateNow { it.copy(bank = null) }
    }

    /** Adds Curfew's service to, or removes it from, the enabled accessibility services. */
    private fun setBlocking(context: Context, on: Boolean) {
        val me = ComponentName(context, BlockerService::class.java)
        val resolver = context.contentResolver
        val others = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':')
            .filter { it.isNotBlank() && ComponentName.unflattenFromString(it) != me }
        val services = if (on) others + me.flattenToString() else others
        Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services.joinToString(":"))
        if (on) Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }

    private fun endIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, Receiver::class.java).setAction(ACTION_END),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun showNotice(context: Context, endEpochMilli: Long) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Bank mode", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        notifications.notify(
            NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_curfew)
                .setContentTitle("Bank mode: blocking is off")
                .setContentText("Blocking comes back on by itself.")
                .setWhen(endEpochMilli)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(
                    Notification.Action.Builder(null, "Turn blocking back on", endIntent(context)).build(),
                )
                .build(),
        )
    }

    /** The end alarm, the notification's button, and boot (bank mode never survives a reboot). */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val boot = intent.action == Intent.ACTION_BOOT_COMPLETED
            if (!boot && intent.action != ACTION_END) return
            val app = context.curfew
            val done = goAsync()
            app.scope.launch {
                try {
                    // After a reboot, only if bank mode was on: blocking may have been switched off by hand.
                    if (!boot || app.stateRepository.state.filterNotNull().first().bank != null) endNow(context)
                } finally {
                    done.finish()
                }
            }
        }
    }
}
