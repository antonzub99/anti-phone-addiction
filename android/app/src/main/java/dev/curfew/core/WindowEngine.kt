package dev.curfew.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Half-open time span [start, end). */
data class Interval(val start: Instant, val end: Instant) {
    operator fun contains(t: Instant): Boolean = !t.isBefore(start) && t.isBefore(end)

    /** What's left of this interval after cutting [other] out: zero, one or two pieces. */
    operator fun minus(other: Interval): List<Interval> {
        if (!other.start.isBefore(end) || !other.end.isAfter(start)) return listOf(this)
        return buildList {
            if (start.isBefore(other.start)) add(Interval(start, other.start))
            if (other.end.isBefore(end)) add(Interval(other.end, end))
        }
    }
}

data class GroupStatus(
    val group: Group,
    /** End of the lock currently in force, or null if the group is unlocked now. */
    val lockedUntil: Instant?,
    /** Start of the next lock (within the coming week) if the group is unlocked now. */
    val nextLockAt: Instant?,
) {
    val locked: Boolean get() = lockedUntil != null
}

/**
 * Turns the schedule + group rules into concrete lock windows. Pure and side-effect free, so
 * tests can pin down the edge cases.
 */
object WindowEngine {

    private const val LOOKAHEAD_DAYS = 8L

    /**
     * Raw (unmerged) windows produced by the schedule of a single calendar [date]: the morning
     * window, and the evening window plus the night after it.
     */
    private fun windowsFor(config: Config, group: Group, date: LocalDate, zone: ZoneId): List<Interval> {
        val schedule = config.scheduleFor(date.dayOfWeek) ?: return emptyList()
        val wake = date.atMinute(schedule.wakeMinute, zone)
        val sleepDate = if (schedule.sleepMinute <= schedule.wakeMinute) date.plusDays(1) else date
        val sleep = sleepDate.atMinute(schedule.sleepMinute, zone)
        if (!sleep.isAfter(wake)) return emptyList()

        val weekday = date.dayOfWeek.value
        val windows = ArrayList<Interval>(2)
        if (group.morningMinutes > 0 && weekday in group.morningDays) {
            val end = minOf(wake.plus(Duration.ofMinutes(group.morningMinutes.toLong())), sleep)
            windows += Interval(wake, end)
        }
        if (group.eveningMinutes > 0 && weekday in group.eveningDays) {
            val start = maxOf(sleep.minus(Duration.ofMinutes(group.eveningMinutes.toLong())), wake)
            // The evening lock runs on through the night until the next wake time, where the next
            // morning window (if any) carries on. With no schedule the next day, it ends at sleep.
            val nextWake = config.scheduleFor(date.plusDays(1).dayOfWeek)
                ?.let { date.plusDays(1).atMinute(it.wakeMinute, zone) }
            windows += Interval(start, maxOf(sleep, nextWake ?: sleep))
        }
        return windows
    }

    /**
     * Windows for [group] around [now], merged so that overlapping or touching windows form one
     * continuous lock, with [pauses] cut out. Covers yesterday (its night may spill past midnight)
     * through the next week.
     */
    private fun mergedWindows(config: Config, group: Group, now: Instant, zone: ZoneId, pauses: List<Interval>): List<Interval> {
        val today = now.atZone(zone).toLocalDate()
        val raw = (-1L..LOOKAHEAD_DAYS)
            .flatMap { windowsFor(config, group, today.plusDays(it), zone) }
            .sortedBy { it.start }
        val merged = ArrayList<Interval>(raw.size)
        for (w in raw) {
            val last = merged.lastOrNull()
            if (last != null && !w.start.isAfter(last.end)) {
                merged[merged.lastIndex] = Interval(last.start, maxOf(last.end, w.end))
            } else {
                merged += w
            }
        }
        return pauses.fold(merged as List<Interval>) { windows, pause -> windows.flatMap { it - pause } }
    }

    fun status(config: Config, group: Group, now: Instant, zone: ZoneId, pauses: List<Interval> = emptyList()): GroupStatus {
        val windows = mergedWindows(config, group, now, zone, pauses)
        val current = windows.firstOrNull { now in it }
        val next = if (current == null) windows.firstOrNull { it.start.isAfter(now) } else null
        return GroupStatus(group, current?.end, next?.start)
    }

    fun statuses(config: Config, now: Instant, zone: ZoneId, pauses: List<Interval> = emptyList()): List<GroupStatus> =
        config.groups.map { status(config, it, now, zone, pauses) }

    /** The next moment any group locks or unlocks; the blocker re-checks the foreground app then. */
    fun nextBoundary(config: Config, now: Instant, zone: ZoneId, pauses: List<Interval> = emptyList()): Instant? =
        statuses(config, now, zone, pauses).mapNotNull { it.lockedUntil ?: it.nextLockAt }.minOrNull()

    private fun LocalDate.atMinute(minuteOfDay: Int, zone: ZoneId): Instant =
        atTime(LocalTime.ofSecondOfDay(minuteOfDay.mod(24 * 60) * 60L)).atZone(zone).toInstant()
}
