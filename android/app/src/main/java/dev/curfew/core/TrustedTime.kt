package dev.curfew.core

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId

/**
 * Network time when the phone has it, so moving the clock forward doesn't end a lock early.
 * Falls back to the phone's clock (spec §7, D1). Frozen locks cover the rest.
 */
object TrustedTime {
    fun now(): Instant =
        try {
            SystemClock.currentNetworkTimeClock().instant()
        } catch (_: DateTimeException) {
            Instant.now()
        }

    fun zone(): ZoneId = ZoneId.systemDefault()

    fun clock(context: Context): Clock = Clock(
        now = now(),
        zone = zone(),
        elapsedMillis = SystemClock.elapsedRealtime(),
        bootCount = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0),
    )
}
