package dev.curfew.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Half-open time span [start, end). */
data class Interval(val start: Instant, val end: Instant) {
    operator fun contains(t: Instant): Boolean = !t.isBefore(start) && t.isBefore(end)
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
 * Turns the schedule + group rules into concrete lock windows. Pure and side-effect free so the
 * accessibility service can call it on every app switch and tests can pin down the edge cases.
 */
object WindowEngine {

    private const val LOOKAHEAD_DAYS = 8L

    /** Raw (unmerged) windows produced by the schedule of a single calendar [date]. */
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
            windows += Interval(start, sleep)
        }
        return windows
    }

    /**
     * Windows for [group] around [now], merged so that overlapping or touching windows form one
     * continuous lock. Covers yesterday (its night may spill past midnight) through the next week.
     */
    private fun mergedWindows(config: Config, group: Group, now: Instant, zone: ZoneId): List<Interval> {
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
        return merged
    }

    fun status(config: Config, group: Group, now: Instant, zone: ZoneId): GroupStatus {
        val windows = mergedWindows(config, group, now, zone)
        val current = windows.firstOrNull { now in it }
        val next = if (current == null) windows.firstOrNull { it.start.isAfter(now) } else null
        return GroupStatus(group, current?.end, next?.start)
    }

    fun statuses(config: Config, now: Instant, zone: ZoneId): List<GroupStatus> =
        config.groups.map { status(config, it, now, zone) }

    /** The locked group containing [packageName], if any. With several, the one that unlocks last. */
    fun lockFor(config: Config, packageName: String, now: Instant, zone: ZoneId): GroupStatus? =
        config.groups
            .asSequence()
            .filter { packageName in it.apps }
            .map { status(config, it, now, zone) }
            .filter { it.locked }
            .maxWithOrNull(compareBy { it.lockedUntil })

    /** The next moment any group locks or unlocks; the blocker re-checks the foreground app then. */
    fun nextBoundary(config: Config, now: Instant, zone: ZoneId): Instant? =
        statuses(config, now, zone).mapNotNull { it.lockedUntil ?: it.nextLockAt }.minOrNull()

    private fun LocalDate.atMinute(minuteOfDay: Int, zone: ZoneId): Instant =
        atTime(LocalTime.ofSecondOfDay(minuteOfDay.mod(24 * 60) * 60L)).atZone(zone).toInstant()
}
