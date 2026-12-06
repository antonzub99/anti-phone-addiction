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
 * That midnight is pinned as an instant when the edit is made, so changing the time zone
 * afterwards can't bring it forward.
 */
@Serializable
data class AppState(
    val active: Config = Config.DEFAULT,
    val pending: Config? = null,
    /** When [pending] applies (epoch millis). Set together with [pending]. */
    val pendingFromEpochMilli: Long? = null,
    val armed: Boolean = false,
    val frozen: List<FrozenLock> = emptyList(),
) {
    /** What the user edits: tomorrow's settings if there are pending changes, otherwise today's. */
    val draft: Config get() = pending ?: active

    private fun pendingDue(clock: Clock): Boolean =
        pending != null && pendingFromEpochMilli != null && clock.now.toEpochMilli() >= pendingFromEpochMilli

    /** The config in force now. */
    fun effective(clock: Clock): Config = if (pendingDue(clock)) pending!! else active

    /** Promotes pending changes once they're due, and drops frozen locks that have ended. */
    fun settled(clock: Clock): AppState {
        val promoted = if (pendingDue(clock)) copy(active = pending!!, pending = null, pendingFromEpochMilli = null) else this
        return promoted.copy(frozen = frozen.filter { it.isLive(clock) })
    }

    fun activeLocks(clock: Clock): List<ActiveLock> {
        val computed = WindowEngine.statuses(effective(clock), clock.now, clock.zone)
            .mapNotNull { s -> s.lockedUntil?.let { ActiveLock(s.group, it) } }
        val held = frozen.filter { it.isLive(clock) }.map { ActiveLock(it.group, it.end(clock)) }
        return (computed + held)
            .groupBy { it.group.id }
            .map { (_, locks) -> locks.reduce { a, b -> ActiveLock(a.group.union(b.group), maxOf(a.until, b.until)) } }
    }

    /**
     * Freezes every lock that is in force now. An existing frozen lock is only ever extended,
     * never shortened. Unchanged locks keep their exact values, so repeated calls are stable.
     *
     * Nothing is frozen before arming: in setup mode every change applies immediately (§4),
     * including one that ends a running lock.
     */
    fun refrozen(clock: Clock): AppState {
        if (!armed) return if (frozen.isEmpty()) this else copy(frozen = emptyList())
        val byGroup = frozen.filter { it.isLive(clock) }
            // Frozen before a reboot: re-pin to this boot's elapsed time, so the wall clock is
            // trusted only from the reboot until the first check after it.
            .map { if (it.bootCount == clock.bootCount) it else freeze(it.group, it.end(clock), clock) }
            .associateByTo(LinkedHashMap()) { it.group.id }
        for (s in WindowEngine.statuses(effective(clock), clock.now, clock.zone)) {
            val until = s.lockedUntil ?: continue
            val old = byGroup[s.group.id]
            byGroup[s.group.id] = when {
                old == null -> freeze(s.group, until, clock)
                // The wall and elapsed clocks are read a moment apart and drift a little, so the
                // same end comes out a few milliseconds different each time. That isn't an extension.
                until < old.end(clock) + FREEZE_SLACK -> old.copy(group = old.group.union(s.group))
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
            s.copy(pending = null, pendingFromEpochMilli = null)
        } else {
            val midnight = clock.today.plusDays(1).atStartOfDay(clock.zone).toInstant()
            s.copy(pending = next, pendingFromEpochMilli = midnight.toEpochMilli())
        }
    }

    /** Drops pending changes that haven't applied yet. Refused during a lock, like any other edit. */
    fun discardPending(clock: Clock): AppState {
        val s = settled(clock)
        return if (s.canEdit(clock)) s.copy(pending = null, pendingFromEpochMilli = null) else s
    }

    fun arm(): AppState = copy(armed = true)

    /** The next moment anything about the locks can change: a window edge, a frozen lock ending, pending changes applying. */
    fun nextBoundary(clock: Clock): Instant? {
        val candidates = buildList {
            WindowEngine.nextBoundary(effective(clock), clock.now, clock.zone)?.let(::add)
            frozen.filter { it.isLive(clock) }.forEach { add(it.end(clock)) }
            pendingFromEpochMilli?.let { add(Instant.ofEpochMilli(it)) }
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

/** A frozen lock is re-pinned only when its window now ends at least this much later. */
private val FREEZE_SLACK: Duration = Duration.ofMinutes(1)

private fun Group.union(other: Group): Group =
    if (other.apps.all { it in apps } && other.domains.all { it in domains }) this
    else copy(apps = apps + other.apps, domains = domains + other.domains)
