package dev.curfew.block

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import dev.curfew.R

/**
 * The persistent "Blocking is off" notification (§9.2), shown when the accessibility service is
 * switched off and removed when it's back. Needs the notification permission from setup.
 */
object ProtectionNotice {
    private const val CHANNEL = "protection"
    private const val ID = 1

    fun show(context: Context) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Blocking switched off", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        notifications.notify(
            ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_curfew)
                .setContentTitle("Blocking is off")
                .setContentText("Curfew was switched off in Accessibility settings. Tap to turn it back on.")
                .setOngoing(true)
                .setContentIntent(open)
                .build(),
        )
    }

    fun hide(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
