package dev.curfew.ui

import dev.curfew.core.TrustedTime
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

fun formatTime(instant: Instant): String = timeFormat.format(instant.atZone(TrustedTime.zone()))

fun formatMinuteOfDay(minute: Int): String = timeFormat.format(LocalTime.of(minute / 60, minute % 60))

/** "22:00" if [instant] is on the same day as [now], "Fri 22:00" otherwise. */
fun formatDayTime(instant: Instant, now: Instant): String {
    val zone = TrustedTime.zone()
    val at = instant.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val time = timeFormat.format(at)
    return if (at.toLocalDate() == today) time else "${dayShort(at.dayOfWeek.value)} $time"
}

fun formatDuration(minutes: Int): String = when {
    minutes == 0 -> "Off"
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

fun dayShort(weekday: Int): String = DayOfWeek.of(weekday).getDisplayName(TextStyle.SHORT, Locale.getDefault())

fun dayNarrow(weekday: Int): String = DayOfWeek.of(weekday).getDisplayName(TextStyle.NARROW, Locale.getDefault())
