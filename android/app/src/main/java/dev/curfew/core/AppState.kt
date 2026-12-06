package dev.curfew.core

import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One reading of every clock the lock logic depends on, taken at the same moment. */
data class Clock(
    /** Trusted wall time (network time when available). */
    val now: Instant,
    val zone: ZoneId,
    /** `SystemClock.elapsedRealtime()`: unaffected by clock or time-zone changes, resets on reboot. */
    val elapsedMillis: Long,
    /** Identifies the current boot, so elapsed readings from an earlier boot are never compared. */
    val bootCount: Int,
) {
    val today: LocalDate get() = now.atZone(zone).toLocalDate()

    fun nextMidnight(): Instant = today.plusDays(1).atStartOfDay(zone).toInstant()
}

/**
 * A lock window that has started, with its end pinned down when it started (spec §7). Within the
 * same boot the elapsed-time deadline wins, so changing the clock, the time zone or the schedule
 * can't end it early. The group is a snapshot, so a group edited or deleted mid-window stays locked.
 */
@Serializable
data class FrozenLock(
    val group: Group,
    val endEpochMilli: Long,
    val endElapsedMillis: Long,
    val bootCount: Int,
) {
    fun isLive(clock: Clock): Boolean =
        if (bootCount == clock.bootCount) clock.elapsedMillis < endElapsedMillis
        else clock.now.toEpochMilli() < endEpochMilli

    /** When the lock ends, in trusted wall time. */
    fun end(clock: Clock): Instant =
        if (bootCount == clock.bootCount) clock.now.plusMillis(endElapsedMillis - clock.elapsedMillis)
        else Instant.ofEpochMilli(endEpochMilli)
}

/** A group that is locked right now, and until when. */
data class ActiveLock(val group: Group, val until: Instant)

/**
 * Everything Curfew persists.
 *
 * Before [armed], edits change [active] immediately. After arming, edits only happen while nothing
 * is locked, and they collect in [pending], which replaces [active] at the next local midnight (§4).
 */
@Serializable
data class AppState(
    val active: Config = Config.DEFAULT,
    val pending: Config? = null,
    /** Epoch day from which [pending] applies. Set together with [pending]. */
    val pendingFromEpochDay: Long? = null,
    val armed: Boolean = false,
    val frozen: List<FrozenLock> = emptyList(),
) {
    /** What the user edits: tomorrow's settings if there are pending changes, otherwise today's. */
    val draft: Config get() = pending ?: active

    private fun pendingDue(today: LocalDate): Boolean =
        pending != null && pendingFromEpochDay != null && today.toEpochDay() >= pendingFromEpochDay

    /** The config in force on [today]. */
    fun effective(today: LocalDate): Config = if (pendingDue(today)) pending!! else active

    /** Promotes pending changes once their day has come, and drops frozen locks that have ended. */
    fun settled(clock: Clock): AppState {
        val promoted = if (pendingDue(clock.today)) copy(active = pending!!, pending = null, pendingFromEpochDay = null) else this
        return promoted.copy(frozen = frozen.filter { it.isLive(clock) })
    }

    fun activeLocks(clock: Clock): List<ActiveLock> {
        val computed = WindowEngine.statuses(effective(clock.today), clock.now, clock.zone)
            .mapNotNull { s -> s.lockedUntil?.let { ActiveLock(s.group, it) } }
        val held = frozen.filter { it.isLive(clock) }.map { ActiveLock(it.group, it.end(clock)) }
        return (computed + held)
            .groupBy { it.group.id }
            .map { (_, locks) -> locks.reduce { a, b -> ActiveLock(a.group.union(b.group), maxOf(a.until, b.until)) } }
    }

    /**
     * Freezes every lock that is in force now. An existing frozen lock is only ever extended,
     * never shortened. Unchanged locks keep their exact values, so repeated calls are stable.
     */
    fun refrozen(clock: Clock): AppState {
        val byGroup = frozen.filter { it.isLive(clock) }.associateByTo(LinkedHashMap()) { it.group.id }
        for (s in WindowEngine.statuses(effective(clock.today), clock.now, clock.zone)) {
            val until = s.lockedUntil ?: continue
            val old = byGroup[s.group.id]
            byGroup[s.group.id] = when {
                old == null -> freeze(s.group, until, clock)
                !old.end(clock).isBefore(until) -> old.copy(group = old.group.union(s.group))
                else -> freeze(s.group.union(old.group), until, clock)
            }
        }
        return copy(frozen = byGroup.values.sortedBy { it.group.id })
    }

    /** No edits while armed and something is locked. */
    fun canEdit(clock: Clock): Boolean = !armed || activeLocks(clock).isEmpty()

    /** Applies an edit following the rules in §4; returns this unchanged if editing isn't allowed now. */
    fun edit(clock: Clock, transform: (Config) -> Config): AppState {
        val s = settled(clock)
        if (!s.armed) return s.copy(active = transform(s.active))
        if (!s.canEdit(clock)) return s
        val next = transform(s.draft)
        return if (next == s.active) {
            s.copy(pending = null, pendingFromEpochDay = null)
        } else {
            s.copy(pending = next, pendingFromEpochDay = clock.today.plusDays(1).toEpochDay())
        }
    }

    fun discardPending(clock: Clock): AppState =
        if (canEdit(clock)) copy(pending = null, pendingFromEpochDay = null) else this

    fun arm(): AppState = copy(armed = true)

    /** The next moment anything about the locks can change: a window edge, a frozen lock ending, pending changes applying. */
    fun nextBoundary(clock: Clock): Instant? {
        val candidates = buildList {
            WindowEngine.nextBoundary(effective(clock.today), clock.now, clock.zone)?.let(::add)
            frozen.filter { it.isLive(clock) }.forEach { add(it.end(clock)) }
            pendingFromEpochDay?.let { add(LocalDate.ofEpochDay(it).atStartOfDay(clock.zone).toInstant()) }
        }
        return candidates.filter { it.isAfter(clock.now) }.minOrNull()
    }

    private fun freeze(group: Group, until: Instant, clock: Clock) = FrozenLock(
        group = group,
        endEpochMilli = until.toEpochMilli(),
        endElapsedMillis = clock.elapsedMillis + Duration.between(clock.now, until).toMillis(),
        bootCount = clock.bootCount,
    )
}

private fun Group.union(other: Group): Group =
    if (other.apps.all { it in apps } && other.domains.all { it in domains }) this
    else copy(apps = apps + other.apps, domains = domains + other.domains)
