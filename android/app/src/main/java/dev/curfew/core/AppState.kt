package dev.curfew.core

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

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
 * Something that ends at a moment pinned down when it began (spec §7). Within the same boot the
 * elapsed-time deadline wins, so changing the clock or the time zone can't move the end. After a
 * reboot the wall-clock end is used until the next check re-pins it to the new boot.
 */
interface PinnedEnd {
    val endEpochMilli: Long
    val endElapsedMillis: Long
    val bootCount: Int

    fun isLive(clock: Clock): Boolean =
        if (bootCount == clock.bootCount) clock.elapsedMillis < endElapsedMillis
        else clock.now.toEpochMilli() < endEpochMilli

    /** When it ends, in trusted wall time. */
    fun end(clock: Clock): Instant =
        if (bootCount == clock.bootCount) clock.now.plusMillis(endElapsedMillis - clock.elapsedMillis)
        else Instant.ofEpochMilli(endEpochMilli)
}

/**
 * A lock window that has started. Its end can't be moved earlier by changing the clock, the time
 * zone or the schedule. The group is a snapshot, so a group edited or deleted mid-window stays locked.
 */
@Serializable
data class FrozenLock(
    val group: Group,
    override val endEpochMilli: Long,
    override val endElapsedMillis: Long,
    override val bootCount: Int,
) : PinnedEnd

/**
 * A pause (§6): nothing is locked from [startEpochMilli] until [endEpochMilli]. Both are pinned
 * when the pause is created (local midnights at that time), so a later time-zone change can't
 * move it.
 */
@Serializable
data class Pause(val id: String, val startEpochMilli: Long, val endEpochMilli: Long) {
    val interval: Interval get() = Interval(Instant.ofEpochMilli(startEpochMilli), Instant.ofEpochMilli(endEpochMilli))
}

/** An emergency unlock (§8) of one group, or of every group when [groupId] is null. */
@Serializable
data class UnlockGrant(
    val groupId: String?,
    override val endEpochMilli: Long,
    override val endElapsedMillis: Long,
    override val bootCount: Int,
) : PinnedEnd {
    fun covers(id: String): Boolean = groupId == null || groupId == id

    fun repinned(clock: Clock): UnlockGrant {
        val end = end(clock)
        return copy(endElapsedMillis = clock.elapsedMillis + Duration.between(clock.now, end).toMillis(), bootCount = clock.bootCount)
    }
}

/** Bank mode (§5.6): blocking is switched off until this ends. */
@Serializable
data class BankSession(
    override val endEpochMilli: Long,
    override val endElapsedMillis: Long,
    override val bootCount: Int,
) : PinnedEnd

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
    val unlocks: List<UnlockGrant> = emptyList(),
    val pauses: List<Pause> = emptyList(),
    /** When each emergency unlock was granted (epoch millis), for the weekly cap. Kept for 90 days. */
    val unlockHistory: List<Long> = emptyList(),
    /** Set while bank mode has blocking switched off; cleared when blocking is back on. */
    val bank: BankSession? = null,
) {
    /** What the user edits: tomorrow's settings if there are pending changes, otherwise today's. */
    val draft: Config get() = pending ?: active

    private fun pendingDue(clock: Clock): Boolean =
        pending != null && pendingFromEpochMilli != null && clock.now.toEpochMilli() >= pendingFromEpochMilli

    /** The config in force now. */
    fun effective(clock: Clock): Config = if (pendingDue(clock)) pending!! else active

    /** Promotes pending changes once they're due, and drops what has ended or aged out. */
    fun settled(clock: Clock): AppState {
        val promoted = if (pendingDue(clock)) copy(active = pending!!, pending = null, pendingFromEpochMilli = null) else this
        val historyStart = clock.now.minus(HISTORY).toEpochMilli()
        return promoted.copy(
            frozen = frozen.filter { it.isLive(clock) },
            // Granted before a reboot: re-pin to this boot, as refrozen() does for locks.
            unlocks = unlocks.filter { it.isLive(clock) }.map { if (it.bootCount == clock.bootCount) it else it.repinned(clock) },
            unlockHistory = unlockHistory.filter { it >= historyStart },
            pauses = pauses.filter { it.endEpochMilli > clock.now.toEpochMilli() },
        )
    }

    private val pauseIntervals: List<Interval> get() = pauses.map { it.interval }

    /** Whether any group (current, pending or frozen) contains [pkg]: a cheap check before reading the clock. */
    fun mentionsApp(pkg: String): Boolean =
        active.groups.any { pkg in it.apps } ||
            pending?.groups.orEmpty().any { pkg in it.apps } ||
            frozen.any { pkg in it.group.apps }

    /** Every group's lock status from the schedule, with pauses applied (frozen locks and unlocks aside). */
    fun statuses(clock: Clock): List<GroupStatus> =
        WindowEngine.statuses(effective(clock), clock.now, clock.zone, pauseIntervals)

    fun activePause(clock: Clock): Pause? = pauses.firstOrNull { clock.now in it.interval }

    /**
     * The first day a pause may start: once armed, its first midnight must be at least 24 hours
     * away (§6). In setup mode, today.
     */
    fun earliestPauseStart(clock: Clock): LocalDate {
        if (!armed) return clock.today
        val notBefore = clock.now.plus(PAUSE_NOTICE)
        var day = clock.today.plusDays(1)
        while (day.atStartOfDay(clock.zone).toInstant().isBefore(notBefore)) day = day.plusDays(1)
        return day
    }

    /** Pauses whole days [start]..[end] (inclusive). Refused during a lock or with too little notice. */
    fun addPause(clock: Clock, id: String, start: LocalDate, end: LocalDate): AppState {
        val s = settled(clock)
        if (!s.canEdit(clock) || start.isBefore(s.earliestPauseStart(clock)) || end.isBefore(start)) return s
        val pause = Pause(
            id = id,
            startEpochMilli = start.atStartOfDay(clock.zone).toInstant().toEpochMilli(),
            endEpochMilli = end.plusDays(1).atStartOfDay(clock.zone).toInstant().toEpochMilli(),
        )
        return s.copy(pauses = (s.pauses + pause).sortedBy { it.startEpochMilli })
    }

    /** Cancels a future pause, or ends a running one now. Always allowed: it only makes things stricter. */
    fun endPause(id: String): AppState = copy(pauses = pauses.filterNot { it.id == id })

    /**
     * The locks in force now, before emergency unlocks. These decide whether settings can be
     * edited and whether the protective Settings pages are guarded: an unlock opens the apps and
     * sites, not a way to switch Curfew off.
     */
    fun scheduledLocks(clock: Clock): List<ActiveLock> {
        val computed = statuses(clock)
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
        for (s in statuses(clock)) {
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

    /** The locks actually blocking apps and sites now: scheduled locks minus emergency unlocks. */
    fun activeLocks(clock: Clock): List<ActiveLock> {
        val live = unlocks.filter { it.isLive(clock) }
        return scheduledLocks(clock).filterNot { lock -> live.any { it.covers(lock.group.id) } }
    }

    /** No edits while armed and something is locked, even if it's unlocked for now. */
    fun canEdit(clock: Clock): Boolean = !armed || scheduledLocks(clock).isEmpty()

    fun unlocksLeft(clock: Clock): Int {
        val weekStart = clock.today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .atStartOfDay(clock.zone).toInstant().toEpochMilli()
        return (effective(clock).weeklyCap - unlockHistory.count { it >= weekStart }).coerceAtLeast(0)
    }

    /**
     * Whether an emergency unlock of [groupId] (null: every group) would be granted now: one of
     * this week's unlocks is left, and the group (or any group) is locked.
     */
    fun canUnlock(clock: Clock, groupId: String?): Boolean {
        if (unlocksLeft(clock) == 0) return false
        val locked = activeLocks(clock)
        return if (groupId == null) locked.isNotEmpty() else locked.any { it.group.id == groupId }
    }

    /**
     * Grants an emergency unlock of [groupId] (null: every group) for [minutes], using one of
     * this week's unlocks. Refused, returning the settled state, unless [canUnlock].
     */
    fun grantUnlock(clock: Clock, groupId: String?, minutes: Int): AppState {
        val s = settled(clock)
        if (!s.canUnlock(clock, groupId) || minutes !in 1..UnlockCode.MAX_MINUTES) return s
        val until = clock.now.plus(Duration.ofMinutes(minutes.toLong()))
        val grant = UnlockGrant(
            groupId = groupId,
            endEpochMilli = until.toEpochMilli(),
            endElapsedMillis = clock.elapsedMillis + Duration.ofMinutes(minutes.toLong()).toMillis(),
            bootCount = clock.bootCount,
        )
        return s.copy(unlocks = s.unlocks + grant, unlockHistory = s.unlockHistory + clock.now.toEpochMilli())
    }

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

    /** Starts bank mode for [length]. Allowed any time: the time limit is the only guard (§5.6). */
    fun startBank(clock: Clock, length: Duration): AppState = copy(
        bank = BankSession(
            endEpochMilli = clock.now.plus(length).toEpochMilli(),
            endElapsedMillis = clock.elapsedMillis + length.toMillis(),
            bootCount = clock.bootCount,
        ),
    )

    /** The next moment anything about the locks can change: a window edge, a frozen lock or an unlock ending, pending changes applying. */
    fun nextBoundary(clock: Clock): Instant? {
        val candidates = buildList {
            WindowEngine.nextBoundary(effective(clock), clock.now, clock.zone, pauseIntervals)?.let(::add)
            pauses.forEach { add(it.interval.start); add(it.interval.end) }
            frozen.filter { it.isLive(clock) }.forEach { add(it.end(clock)) }
            unlocks.filter { it.isLive(clock) }.forEach { add(it.end(clock)) }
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

/** How far ahead a pause must be booked once armed (§6). */
private val PAUSE_NOTICE: Duration = Duration.ofHours(24)

/** How long unlock history is kept (§10). */
private val HISTORY: Duration = Duration.ofDays(90)

/** A frozen lock is re-pinned only when its window now ends at least this much later. */
private val FREEZE_SLACK: Duration = Duration.ofMinutes(1)

private fun Group.union(other: Group): Group =
    if (other.apps.all { it in apps } && other.domains.all { it in domains }) this
    else copy(apps = apps + other.apps, domains = domains + other.domains)
