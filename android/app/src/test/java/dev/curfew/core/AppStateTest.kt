package dev.curfew.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class AppStateTest {

    private val berlin = ZoneId.of("Europe/Berlin")

    // Every day: wake 08:00, sleep 00:00 → locked 22:00 until 10:00 the next morning.
    private val config = Config(
        schedules = listOf(DaySchedule("all", 8 * 60, 0, ALL_DAYS)),
        groups = listOf(Group("social", "Social", apps = setOf("insta"), domains = setOf("x.com"))),
    )
    private val armed = AppState(active = config, armed = true)

    private fun at(text: String) = LocalDateTime.parse(text).atZone(berlin).toInstant()

    /** A clock whose elapsed time is measured from 2026-12-07T00:00 in this boot. */
    private fun clock(text: String, zone: ZoneId = berlin, boot: Int = 1, shiftMillis: Long = 0): Clock {
        val now = LocalDateTime.parse(text).atZone(zone).toInstant()
        val elapsed = now.toEpochMilli() - at("2026-12-07T00:00").toEpochMilli() - shiftMillis
        return Clock(now, zone, elapsed, boot)
    }

    @Test fun `bank mode ends after its length, whatever the wall clock does`() {
        val start = clock("2026-12-07T08:30")
        val bank = armed.startBank(start, java.time.Duration.ofMinutes(5)).bank!!
        assertTrue(bank.isLive(clock("2026-12-07T08:34")))
        // Five minutes have passed, but the wall clock was moved back an hour.
        assertFalse(bank.isLive(clock("2026-12-07T07:35", shiftMillis = -3_600_000)))
    }

    @Test fun `unarmed edits apply immediately`() {
        val s = AppState(active = config).edit(clock("2026-12-07T09:00")) { it.copy(weeklyCap = 5) }
        assertEquals(5, s.active.weeklyCap)
        assertNull(s.pending)
    }

    @Test fun `armed edits are refused during a lock`() {
        val c = clock("2026-12-07T09:00")
        assertFalse(armed.canEdit(c))
        assertEquals(armed, armed.edit(c) { it.copy(weeklyCap = 5) })
    }

    @Test fun `armed edits outside a lock wait for the next midnight`() {
        val s = armed.edit(clock("2026-12-07T12:00")) { it.copy(weeklyCap = 5) }
        assertEquals(3, s.effective(clock("2026-12-07T23:59")).weeklyCap)
        assertEquals(5, s.effective(clock("2026-12-08T00:00")).weeklyCap)
        assertEquals(5, s.draft.weeklyCap)
    }

    @Test fun `edits build on the pending draft and reverting clears it`() {
        val c = clock("2026-12-07T12:00")
        val s = armed.edit(c) { it.copy(weeklyCap = 5) }.edit(c) { it.copy(silenceNotifications = false) }
        assertEquals(5, s.draft.weeklyCap)
        assertFalse(s.draft.silenceNotifications)
        val reverted = s.edit(c) { config }
        assertNull(reverted.pending)
    }

    @Test fun `settled promotes pending changes on their day`() {
        val s = armed.edit(clock("2026-12-07T12:00")) { it.copy(weeklyCap = 5) }
        val next = s.settled(clock("2026-12-08T12:00"))
        assertEquals(5, next.active.weeklyCap)
        assertNull(next.pending)
    }

    @Test fun `a frozen lock survives setting the clock forward`() {
        val frozen = armed.refrozen(clock("2026-12-07T09:00"))
        // Wall clock jumps to 11:00 but only 30 real minutes have passed.
        val jumped = clock("2026-12-07T11:00", shiftMillis = 90 * 60_000L)
        val locks = frozen.activeLocks(jumped)
        assertEquals(1, locks.size)
        // 30 real minutes are left, so on the shifted wall clock it now ends at 11:30.
        assertEquals(at("2026-12-07T11:30"), locks.single().until)
    }

    @Test fun `a frozen lock survives a time-zone change`() {
        val frozen = armed.refrozen(clock("2026-12-07T09:00"))
        // Same instant, now in Helsinki (an hour ahead): locally it's 10:30, past the window there,
        // but the frozen lock still ends at 10:00 Berlin time.
        val helsinki = Clock(at("2026-12-07T09:30"), ZoneId.of("Europe/Helsinki"), 9 * 3_600_000L + 30 * 60_000L, 1)
        assertEquals(at("2026-12-07T10:00"), frozen.activeLocks(helsinki).single().until)
    }

    @Test fun `a frozen lock survives the group being deleted mid-window`() {
        val c = clock("2026-12-07T09:00")
        val frozen = armed.refrozen(c).copy(active = config.removeGroup("social"))
        val locks = frozen.activeLocks(clock("2026-12-07T09:30"))
        assertEquals(setOf("insta"), locks.single().group.apps)
    }

    @Test fun `after a reboot the frozen lock falls back to wall time`() {
        // No schedule left, so only the frozen lock can be in force.
        val frozen = armed.refrozen(clock("2026-12-07T09:00")).copy(active = Config())
        val rebooted = Clock(at("2026-12-07T09:30"), berlin, elapsedMillis = 60_000, bootCount = 2)
        assertTrue(frozen.activeLocks(rebooted).isNotEmpty())
        val later = Clock(at("2026-12-07T10:01"), berlin, elapsedMillis = 60_000, bootCount = 2)
        assertTrue(frozen.activeLocks(later).isEmpty())
    }

    @Test fun `refrozen is stable when nothing changed`() {
        val once = armed.refrozen(clock("2026-12-07T09:00"))
        assertEquals(once, once.refrozen(clock("2026-12-07T09:10")))
    }

    @Test fun `refrozen ignores jitter between the wall and elapsed clocks`() {
        val once = armed.refrozen(clock("2026-12-07T09:00"))
        // The elapsed clock reads 5 ms behind the wall clock compared with last time.
        assertEquals(once, once.refrozen(clock("2026-12-07T09:10", shiftMillis = 5)))
        assertEquals(once, once.refrozen(clock("2026-12-07T09:10", shiftMillis = -5)))
    }

    @Test fun `a frozen lock is extended when its window now ends later`() {
        val once = armed.refrozen(clock("2026-12-07T09:00"))
        // The clock is set to 22:30, inside the evening lock, which runs on to 10:00 tomorrow.
        val jumped = clock("2026-12-07T22:30", shiftMillis = 13 * 3_600_000L)
        val again = once.refrozen(jumped)
        assertEquals(at("2026-12-08T10:00"), again.activeLocks(jumped).single().until)
        // Setting the clock back doesn't shorten it: 11 h 20 real minutes are still left.
        val back = clock("2026-12-07T09:40")
        assertEquals(at("2026-12-07T21:00"), again.refrozen(back).activeLocks(back).single().until)
    }

    @Test fun `a frozen lock keeps apps and sites removed by an edit that applies mid-window`() {
        // Sleep at 01:00, so the evening lock runs from 23:00 across midnight until 10:00.
        val late = armed.copy(active = config.copy(schedules = listOf(DaySchedule("all", 8 * 60, 60, ALL_DAYS))))
        val edited = late.edit(clock("2026-12-07T12:00")) { c -> c.updateGroup("social") { it.copy(apps = emptySet()) } }
        val frozen = edited.settled(clock("2026-12-07T23:30")).refrozen(clock("2026-12-07T23:30"))
        val after = clock("2026-12-08T00:10")
        val promoted = frozen.settled(after).refrozen(after)
        assertNull(promoted.pending)
        assertEquals(emptySet<String>(), promoted.active.group("social")?.apps)
        val lock = promoted.activeLocks(after).single()
        assertEquals(setOf("insta"), lock.group.apps)
        assertEquals(at("2026-12-08T10:00"), lock.until)
        assertFalse(promoted.canEdit(after))
    }

    @Test fun `nothing is frozen before arming, and setup-mode edits end a lock at once`() {
        val c = clock("2026-12-07T09:00")
        val setup = AppState(active = config).refrozen(c)
        assertTrue(setup.frozen.isEmpty())
        assertTrue(setup.edit(c) { it.removeGroup("social") }.activeLocks(c).isEmpty())
        // Locks frozen by an earlier version are dropped too.
        assertTrue(armed.refrozen(c).copy(armed = false).refrozen(c).frozen.isEmpty())
    }

    @Test fun `arming during a lock freezes it`() {
        val c = clock("2026-12-07T09:00")
        val s = AppState(active = config).refrozen(c).arm().refrozen(c)
        assertEquals(1, s.frozen.size)
        assertFalse(s.canEdit(c))
    }

    @Test fun `settled drops frozen locks that have ended and is stable`() {
        val frozen = armed.refrozen(clock("2026-12-07T09:00"))
        assertEquals(frozen, frozen.settled(clock("2026-12-07T09:59")))
        val after = frozen.settled(clock("2026-12-07T10:00"))
        assertTrue(after.frozen.isEmpty())
        assertEquals(after, after.settled(clock("2026-12-07T10:00")).refrozen(clock("2026-12-07T10:00")))
    }

    @Test fun `an edit on the day pending changes are due builds on them`() {
        val s = armed.edit(clock("2026-12-07T12:00")) { it.copy(weeklyCap = 5) }
        val next = s.edit(clock("2026-12-08T12:00")) { it.copy(silenceNotifications = false) }
        assertEquals(5, next.active.weeklyCap)
        assertEquals(5, next.pending?.weeklyCap)
        assertTrue(next.active.silenceNotifications)
        assertEquals(at("2026-12-09T00:00"), next.nextBoundary(clock("2026-12-08T23:00")))
    }

    @Test fun `discarding after pending changes have applied keeps them`() {
        val s = armed.edit(clock("2026-12-07T12:00")) { it.copy(weeklyCap = 5) }
        val discarded = s.discardPending(clock("2026-12-08T12:00"))
        assertEquals(5, discarded.active.weeklyCap)
        assertNull(discarded.pending)
    }

    @Test fun `next boundary is when a frozen lock ends`() {
        val frozen = armed.refrozen(clock("2026-12-07T09:00")).copy(active = Config())
        assertEquals(at("2026-12-07T10:00"), frozen.nextBoundary(clock("2026-12-07T09:30")))
        assertNull(frozen.nextBoundary(clock("2026-12-07T10:00")))
    }

    @Test fun `next boundary includes pending changes applying at midnight`() {
        val s = armed.copy(active = Config(groups = config.groups)).edit(clock("2026-12-07T12:00")) { it.copy(weeklyCap = 5) }
        assertEquals(at("2026-12-08T00:00"), s.nextBoundary(clock("2026-12-07T12:00")))
    }

    @Test fun `discarding pending changes is refused during a lock`() {
        val s = armed.edit(clock("2026-12-07T12:00")) { it.copy(weeklyCap = 5) }
        assertEquals(s, s.discardPending(clock("2026-12-07T22:30")))
        assertNull(s.discardPending(clock("2026-12-07T12:30")).pending)
    }

    @Test fun `active locks expose the domains to block`() {
        val locks = armed.activeLocks(clock("2026-12-07T09:00"))
        assertEquals(setOf("x.com"), locks.single().group.domains)
        assertEquals(at("2026-12-07T10:00"), locks.single().until)
    }

    @Test fun `changing the time zone doesn't bring pending changes forward`() {
        val s = armed.edit(clock("2026-12-07T21:55")) { it.copy(weeklyCap = 5) }
        // A minute later, seen from Kiritimati (UTC+14), where it's already the next afternoon.
        val kiritimati = Clock(at("2026-12-07T21:56"), ZoneId.of("Pacific/Kiritimati"), 0, 1)
        assertEquals(3, s.effective(kiritimati).weeklyCap)
        assertEquals(3, s.settled(kiritimati).active.weeklyCap)
    }

    @Test fun `a frozen lock is re-pinned to the new boot`() {
        // No schedule left, so only the frozen lock can be in force.
        val frozen = armed.refrozen(clock("2026-12-07T09:00")).copy(active = Config())
        val rebooted = Clock(at("2026-12-07T09:30"), berlin, elapsedMillis = 60_000, bootCount = 2)
        val repinned = frozen.refrozen(rebooted)
        assertEquals(2, repinned.frozen.single().bootCount)
        // After the re-pin, moving the wall clock forward no longer ends the lock.
        val jumped = Clock(at("2026-12-07T11:00"), berlin, elapsedMillis = 60_000 + 10 * 60_000L, bootCount = 2)
        assertTrue(repinned.activeLocks(jumped).isNotEmpty())
        val later = Clock(at("2026-12-07T09:35"), berlin, elapsedMillis = 60_000 + 5 * 60_000L, bootCount = 2)
        assertEquals(repinned, repinned.refrozen(later))
    }

    @Test fun `an unlock opens the group but keeps settings locked`() {
        val c = clock("2026-12-07T09:00")
        val s = armed.grantUnlock(c, "social", 10)
        assertTrue(s.activeLocks(clock("2026-12-07T09:05")).isEmpty())
        assertFalse(s.canEdit(clock("2026-12-07T09:05")))
        assertEquals(1, s.scheduledLocks(clock("2026-12-07T09:05")).size)
        assertEquals(1, s.activeLocks(clock("2026-12-07T09:10")).size)
    }

    @Test fun `an unlock can't be stretched by moving the clock`() {
        val s = armed.grantUnlock(clock("2026-12-07T09:00"), null, 10)
        // Wall clock set back 30 minutes, but 11 real minutes have passed.
        val setBack = clock("2026-12-07T08:41", shiftMillis = -40 * 60_000L)
        assertTrue(s.unlocks.none { it.isLive(setBack) })
    }

    @Test fun `unlocks are refused when nothing is locked or the week's cap is used`() {
        assertEquals(armed, armed.grantUnlock(clock("2026-12-07T12:00"), "social", 10))
        var s = armed
        repeat(3) { i -> s = s.grantUnlock(clock("2026-12-07T09:0$i"), "social", 1) }
        assertEquals(3, s.unlockHistory.size)
        assertEquals(0, s.unlocksLeft(clock("2026-12-07T09:30")))
        assertEquals(s.settled(clock("2026-12-07T09:30")), s.grantUnlock(clock("2026-12-07T09:30"), "social", 1))
    }

    @Test fun `the cap resets on Monday`() {
        var s = armed
        // Sunday 2026-12-13, evening lock.
        repeat(3) { i -> s = s.grantUnlock(clock("2026-12-13T22:0$i"), "social", 1) }
        assertEquals(0, s.unlocksLeft(clock("2026-12-13T23:00")))
        assertEquals(3, s.unlocksLeft(clock("2026-12-14T09:00")))
    }

    @Test fun `an unlock of a group that isn't locked is refused`() {
        assertEquals(armed, armed.grantUnlock(clock("2026-12-07T09:00"), "other", 10))
    }

    @Test fun `next boundary includes an unlock ending`() {
        val s = armed.grantUnlock(clock("2026-12-07T09:00"), "social", 10)
        assertEquals(at("2026-12-07T09:10"), s.nextBoundary(clock("2026-12-07T09:01")))
    }

    @Test fun `a pause lifts every lock between its midnights`() {
        // Booked on Monday noon for Wednesday 9–Thursday 10 December.
        val s = armed.addPause(clock("2026-12-07T12:00"), "p", LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-10"))
        assertEquals(1, s.pauses.size)
        assertTrue(s.activeLocks(clock("2026-12-09T09:00")).isEmpty())
        assertTrue(s.activeLocks(clock("2026-12-10T23:00")).isEmpty())
        assertTrue(s.activeLocks(clock("2026-12-11T09:00")).isNotEmpty())
        // Tuesday's evening lock runs until midnight, when the pause starts.
        assertEquals(at("2026-12-09T00:00"), s.activeLocks(clock("2026-12-08T23:00")).single().until)
    }

    @Test fun `once armed, a pause needs 24 hours notice`() {
        val c = clock("2026-12-07T12:00")
        assertEquals(LocalDate.parse("2026-12-09"), armed.earliestPauseStart(c))
        assertEquals(armed, armed.addPause(c, "p", LocalDate.parse("2026-12-08"), LocalDate.parse("2026-12-08")))
        assertEquals(LocalDate.parse("2026-12-07"), AppState(active = config).earliestPauseStart(c))
    }

    @Test fun `pauses can't be added during a lock but can always be ended`() {
        val booked = armed.addPause(clock("2026-12-07T12:00"), "p", LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-09"))
        assertEquals(booked, booked.addPause(clock("2026-12-07T22:30"), "q", LocalDate.parse("2026-12-12"), LocalDate.parse("2026-12-12")))
        assertTrue(booked.endPause("p").pauses.isEmpty())
        // Ending a running pause brings the lock back at once.
        assertTrue(booked.endPause("p").activeLocks(clock("2026-12-09T09:00")).isNotEmpty())
    }

    @Test fun `a time-zone change doesn't move a pause`() {
        val s = armed.addPause(clock("2026-12-07T12:00"), "p", LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-09"))
        // 23:30 Tuesday in Berlin is already Wednesday in Kiritimati, but the pause hasn't started.
        val kiritimati = Clock(at("2026-12-08T23:30"), ZoneId.of("Pacific/Kiritimati"), 0, 1)
        assertEquals(null, s.activePause(kiritimati))
    }

    @Test fun `next boundary includes a pause ending beyond the lookahead`() {
        val s = armed.copy(active = config).addPause(clock("2026-12-07T12:00"), "p", LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-30"))
        assertEquals(at("2026-12-31T00:00"), s.nextBoundary(clock("2026-12-20T12:00")))
    }

    @Test fun `ended pauses are dropped when settling`() {
        val s = armed.addPause(clock("2026-12-07T12:00"), "p", LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-09"))
        assertTrue(s.settled(clock("2026-12-10T00:00")).pauses.isEmpty())
    }

    @Test fun `an unlock of one group leaves the others locked`() {
        val two = armed.copy(active = config.copy(groups = config.groups + Group("games", "Games", apps = setOf("chess"))))
        val c = clock("2026-12-07T09:00")
        val s = two.grantUnlock(c, "social", 10)
        assertEquals(listOf("games"), s.activeLocks(c).map { it.group.id })
        assertFalse(s.canUnlock(c, "social"))
        assertTrue(s.canUnlock(c, "games"))
        assertTrue(s.canUnlock(c, null))
        // "All groups" opens the rest, and then there is nothing left to unlock.
        val all = s.grantUnlock(c, null, 10)
        assertTrue(all.activeLocks(c).isEmpty())
        assertFalse(all.canUnlock(c, null))
        assertEquals(2, all.scheduledLocks(c).size)
        assertEquals(1, all.unlocksLeft(c))
    }

    @Test fun `unlock minutes outside the protocol's range are refused`() {
        val c = clock("2026-12-07T09:00")
        assertEquals(armed, armed.grantUnlock(c, "social", 0))
        assertEquals(armed, armed.grantUnlock(c, "social", 1441))
        assertEquals(1, armed.grantUnlock(c, "social", 1440).unlocks.size)
    }

    @Test fun `the week starts at Monday midnight exactly`() {
        var s = armed
        repeat(3) { i -> s = s.grantUnlock(clock("2026-12-13T22:0$i"), "social", 1) }
        assertEquals(0, s.unlocksLeft(clock("2026-12-13T23:59")))
        assertEquals(3, s.unlocksLeft(clock("2026-12-14T00:00")))
        // One used on Monday morning still counts on the following Sunday night.
        s = s.grantUnlock(clock("2026-12-14T08:30"), "social", 1)
        assertEquals(2, s.unlocksLeft(clock("2026-12-20T23:59")))
        assertEquals(3, s.unlocksLeft(clock("2026-12-21T00:00")))
    }

    @Test fun `the week keeps its start across a daylight-saving change`() {
        // Berlin's clocks go forward on Sunday 2026-03-29.
        val s = armed.grantUnlock(clock("2026-03-23T09:00"), "social", 1)
        assertEquals(2, s.unlocksLeft(clock("2026-03-29T22:30")))
        assertEquals(3, s.unlocksLeft(clock("2026-03-30T00:00")))
    }

    @Test fun `a lowered cap never goes negative`() {
        var s = armed
        repeat(3) { i -> s = s.grantUnlock(clock("2026-12-07T09:0$i"), "social", 1) }
        assertEquals(0, s.copy(active = config.copy(weeklyCap = 1)).unlocksLeft(clock("2026-12-07T09:30")))
    }

    @Test fun `unlock history is kept for 90 days`() {
        val s = armed.grantUnlock(clock("2026-12-07T09:00"), "social", 1)
        assertEquals(1, s.settled(clock("2027-03-06T12:00")).unlockHistory.size)
        assertTrue(s.settled(clock("2027-03-08T12:00")).unlockHistory.isEmpty())
    }

    @Test fun `an unlock is re-pinned after a reboot, then can't be stretched`() {
        val s = armed.grantUnlock(clock("2026-12-07T09:00"), "social", 30)
        val rebooted = Clock(at("2026-12-07T09:10"), berlin, elapsedMillis = 60_000, bootCount = 2)
        val settled = s.settled(rebooted)
        assertEquals(2, settled.unlocks.single().bootCount)
        assertEquals(at("2026-12-07T09:30"), settled.unlocks.single().end(rebooted))
        assertEquals(settled, settled.settled(rebooted))
        // 21 real minutes later, with the wall clock set back to 08:00.
        val setBack = Clock(at("2026-12-07T08:00"), berlin, elapsedMillis = 60_000 + 21 * 60_000L, bootCount = 2)
        assertTrue(settled.settled(setBack).unlocks.isEmpty())
    }

    @Test fun `an unlock doesn't open settings, pauses or pending changes`() {
        val pending = armed.edit(clock("2026-12-07T12:00")) { it.copy(weeklyCap = 5) }
        val s = pending.grantUnlock(clock("2026-12-07T22:00"), null, 60)
        val c = clock("2026-12-07T22:10")
        assertTrue(s.activeLocks(c).isEmpty())
        assertEquals(s, s.edit(c) { it.removeGroup("social") })
        assertEquals(s, s.discardPending(c))
        assertEquals(s, s.addPause(c, "p", LocalDate.parse("2026-12-12"), LocalDate.parse("2026-12-12")))
    }

    @Test fun `on a Sunday afternoon the first day a pause can start is Tuesday`() {
        assertEquals(LocalDate.parse("2026-12-08"), armed.earliestPauseStart(clock("2026-12-06T15:00")))
        // Exactly 24 hours ahead is enough.
        assertEquals(LocalDate.parse("2026-12-08"), armed.earliestPauseStart(clock("2026-12-07T00:00")))
        assertEquals(LocalDate.parse("2026-12-09"), armed.earliestPauseStart(clock("2026-12-07T00:01")))
    }

    @Test fun `a pause that ends before it starts is refused`() {
        val c = clock("2026-12-07T12:00")
        assertEquals(armed, armed.addPause(c, "p", LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-09")))
    }

    @Test fun `cancelling a pause mid-lock extends the frozen lock to the window's real end`() {
        // Sleep at 01:00, so the evening lock runs 23:00 until 10:00, and the pause cuts it at midnight.
        val late = armed.copy(active = config.copy(schedules = listOf(DaySchedule("all", 8 * 60, 60, ALL_DAYS))))
        val booked = late.addPause(clock("2026-12-07T12:00"), "p", LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-09"))
        val c = clock("2026-12-08T23:30")
        val frozen = booked.refrozen(c)
        assertEquals(at("2026-12-09T00:00"), frozen.scheduledLocks(c).single().until)
        val cancelled = frozen.endPause("p").refrozen(c)
        assertEquals(at("2026-12-09T10:00"), cancelled.scheduledLocks(c).single().until)
        assertEquals(at("2026-12-09T10:00"), cancelled.frozen.single().end(c))
    }

    @Test fun `a running pause allows edits, which still wait for midnight`() {
        val booked = armed.addPause(clock("2026-12-07T12:00"), "p", LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-09"))
        val c = clock("2026-12-09T09:00")
        assertTrue(booked.canEdit(c))
        val edited = booked.edit(c) { it.removeGroup("social") }
        assertEquals(1, edited.effective(clock("2026-12-09T23:59")).groups.size)
        // Ending the pause brings today's lock back, and with it the edit rules.
        assertFalse(edited.endPause("p").canEdit(c))
    }

    @Test fun `next boundary includes a pause starting`() {
        val unscheduled = armed.copy(active = Config(groups = config.groups))
        val s = unscheduled.addPause(clock("2026-12-07T12:00"), "p", LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-09"))
        assertEquals(at("2026-12-09T00:00"), s.nextBoundary(clock("2026-12-07T13:00")))
        assertEquals(at("2026-12-10T00:00"), s.nextBoundary(clock("2026-12-09T13:00")))
    }
}
