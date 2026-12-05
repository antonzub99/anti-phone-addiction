package dev.curfew.core

import android.os.SystemClock
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId

/**
 * Network time when the phone has it, so moving the clock forward doesn't end a lock early.
 * Falls back to the phone's clock (spec §7, D1). Frozen windows across clock changes come in M2.
 */
object TrustedTime {
    fun now(): Instant =
        try {
            SystemClock.currentNetworkTimeClock().instant()
        } catch (_: DateTimeException) {
            Instant.now()
        }

    fun zone(): ZoneId = ZoneId.systemDefault()
}
