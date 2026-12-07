package dev.curfew.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek

/** Something worth counting (§10): blocked attempts, the tamper log, and bank mode (§5.6). */
enum class EventType(val isTamper: Boolean) {
    BLOCKED_APP(false),
    BLOCKED_SITE(false),
    SETTINGS_PAGE_BLOCKED(true),
    CLOCK_CHANGED(true),
    TIME_ZONE_CHANGED(true),
    BLOCKING_SWITCHED_OFF(true),
    ADMIN_DEACTIVATED(true),
    /** Blocking switched off for a few minutes so a banking app will run. Not tampering. */
    BANK_MODE(false),
    ;

    val isBlock: Boolean get() = this == BLOCKED_APP || this == BLOCKED_SITE
}

data class Event(val at: Instant, val type: EventType, val groupId: String? = null, val target: String? = null) {
    /** One tab-separated line; fields can't contain tabs or newlines. */
    fun toLine(): String = listOf(at.toEpochMilli().toString(), type.name, groupId.orEmpty(), target.orEmpty())
        .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }

    companion object {
        /** Null for a line it can't read (a torn write, or a type from a newer version). */
        fun parse(line: String): Event? {
            val parts = line.split('\t')
            if (parts.size != 4) return null
            val at = parts[0].toLongOrNull()?.let(Instant::ofEpochMilli) ?: return null
            val type = EventType.entries.firstOrNull { it.name == parts[1] } ?: return null
            return Event(at, type, parts[2].ifEmpty { null }, parts[3].ifEmpty { null })
        }
    }
}

data class Stats(
    val blockedToday: Int,
    /** Group id to attempts today, most first. */
    val blockedTodayByGroup: List<Pair<String, Int>>,
    /** App package or website to attempts today, most first. */
    val blockedTodayByTarget: List<Pair<String, Int>>,
    val unlocksToday: Int,
    val unlocksThisWeek: Int,
    val unlocksThisMonth: Int,
    val unlocksAll: Int,
    val bankModeThisWeek: Int,
    /** Days in a row, up to and including today, without an emergency unlock or a tamper event. */
    val streakDays: Int,
    /** Blocked attempts by hour of day (0–23) over the last [hourDays] days, today included. */
    val attemptsByHour: List<Int>,
    val hourDays: Int,
    /** Most recent first. */
    val tamper: List<Event>,
)

object StatsCalculator {
    val RETENTION: Duration = Duration.ofDays(90)

    fun compute(
        events: List<Event>,
        unlockHistory: List<Long>,
        clock: Clock,
        /** When Curfew was installed: the streak can't be longer than that. */
        since: Instant,
        hourDays: Int = 7,
    ): Stats {
        val today = clock.today
        fun dayOf(at: Instant): LocalDate = at.atZone(clock.zone).toLocalDate()

        val blocks = events.filter { it.type.isBlock }
        val blocksToday = blocks.filter { dayOf(it.at) == today }
        val unlockDays = unlockHistory.map { dayOf(Instant.ofEpochMilli(it)) }
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val tamper = events.filter { it.type.isTamper }

        val dirtyDays = (unlockDays + tamper.map { dayOf(it.at) }).toSet()
        val firstDay = dayOf(since)
        var streak = 0
        var day = today
        while (!day.isBefore(firstDay) && day !in dirtyDays) {
            streak++
            day = day.minusDays(1)
        }

        val hourStart = today.minusDays(hourDays - 1L)
        val byHour = IntArray(24)
        blocks.filter { !dayOf(it.at).isBefore(hourStart) }.forEach { byHour[it.at.atZone(clock.zone).hour]++ }

        return Stats(
            blockedToday = blocksToday.size,
            blockedTodayByGroup = blocksToday.groupingBy { it.groupId.orEmpty() }.eachCount().toList().sortedByDescending { it.second },
            blockedTodayByTarget = blocksToday.groupingBy { it.target.orEmpty() }.eachCount().toList().sortedByDescending { it.second },
            unlocksToday = unlockDays.count { it == today },
            unlocksThisWeek = unlockDays.count { !it.isBefore(weekStart) },
            unlocksThisMonth = unlockDays.count { it.year == today.year && it.month == today.month },
            unlocksAll = unlockDays.size,
            bankModeThisWeek = events.count { it.type == EventType.BANK_MODE && !dayOf(it.at).isBefore(weekStart) },
            streakDays = streak,
            attemptsByHour = byHour.toList(),
            hourDays = hourDays,
            tamper = tamper.sortedByDescending { it.at },
        )
    }
}
