package dev.curfew.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class AppStateTest {

    private val berlin = ZoneId.of("Europe/Berlin")

    // Every day: wake 08:00, sleep 00:00 → locks 08:00–10:00 and 22:00–00:00.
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
        assertEquals(3, s.effective(clock("2026-12-07T23:59").today).weeklyCap)
        assertEquals(5, s.effective(clock("2026-12-08T00:00").today).weeklyCap)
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
}
