package dev.curfew.core

import kotlinx.serialization.Serializable
import java.time.DayOfWeek

/** ISO weekday numbers: 1 = Monday … 7 = Sunday. */
typealias Weekday = Int

val ALL_DAYS: Set<Weekday> = (1..7).toSet()

/**
 * Wake and sleep times shared by one or more weekdays, like an alarm card.
 * Times are minutes after local midnight. If [sleepMinute] <= [wakeMinute], sleep falls on the
 * next calendar day, and that night still belongs to this schedule's weekday.
 */
@Serializable
data class DaySchedule(
    val id: String,
    val wakeMinute: Int,
    val sleepMinute: Int,
    val days: Set<Weekday>,
)

/** A named set of apps (and later, websites) with its own lock rules relative to wake/sleep. */
@Serializable
data class Group(
    val id: String,
    val name: String,
    val apps: Set<String> = emptySet(),
    val domains: Set<String> = emptySet(),
    /** Lock this many minutes after waking. 0 disables the morning window. */
    val morningMinutes: Int = 120,
    /** Lock this many minutes before sleep. 0 disables the evening window. */
    val eveningMinutes: Int = 120,
    val morningDays: Set<Weekday> = ALL_DAYS,
    val eveningDays: Set<Weekday> = ALL_DAYS,
)

@Serializable
data class Config(
    val schedules: List<DaySchedule> = emptyList(),
    val groups: List<Group> = emptyList(),
    val weeklyCap: Int = 3,
    val silenceNotifications: Boolean = true,
) {
    fun scheduleFor(day: DayOfWeek): DaySchedule? = schedules.firstOrNull { day.value in it.days }

    fun group(id: String): Group? = groups.firstOrNull { it.id == id }

    /** Weekdays not covered by any schedule (nothing is locked on them). */
    val unscheduledDays: Set<Weekday> get() = ALL_DAYS - schedules.flatMap { it.days }.toSet()

    fun addSchedule(s: DaySchedule): Config = copy(schedules = schedules + s)

    fun updateSchedule(id: String, transform: (DaySchedule) -> DaySchedule): Config =
        copy(schedules = schedules.map { if (it.id == id) transform(it) else it })

    fun removeSchedule(id: String): Config = copy(schedules = schedules.filterNot { it.id == id })

    /**
     * Toggles [day] on schedule [id]. A weekday belongs to at most one schedule, so turning it on
     * here takes it away from whichever schedule had it.
     */
    fun toggleScheduleDay(id: String, day: Weekday): Config {
        val target = schedules.firstOrNull { it.id == id } ?: return this
        val turningOn = day !in target.days
        return copy(
            schedules = schedules.map {
                when {
                    it.id == id -> it.copy(days = if (turningOn) it.days + day else it.days - day)
                    turningOn -> it.copy(days = it.days - day)
                    else -> it
                }
            },
        )
    }

    fun addGroup(g: Group): Config = copy(groups = groups + g)

    fun updateGroup(id: String, transform: (Group) -> Group): Config =
        copy(groups = groups.map { if (it.id == id) transform(it) else it })

    fun removeGroup(id: String): Config = copy(groups = groups.filterNot { it.id == id })

    companion object {
        /** First-run starting point; the user adjusts it during setup. */
        val DEFAULT = Config(
            schedules = listOf(
                DaySchedule("weekdays", wakeMinute = 8 * 60, sleepMinute = 0, days = setOf(1, 2, 3, 4, 5)),
                DaySchedule("weekend", wakeMinute = 10 * 60, sleepMinute = 60, days = setOf(6, 7)),
            ),
            groups = listOf(
                Group(
                    id = "social",
                    name = "Social",
                    apps = setOf("com.instagram.android", "com.twitter.android"),
                    domains = setOf("instagram.com", "x.com", "twitter.com"),
                ),
            ),
        )
    }
}
