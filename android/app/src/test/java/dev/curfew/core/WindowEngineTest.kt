package dev.curfew.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class WindowEngineTest {

    private val zone = ZoneId.of("Europe/Berlin")

    // Weekdays: wake 08:00, sleep 00:00. Weekend: wake 10:30, sleep 01:30 (next day).
    private val config = Config(
        schedules = listOf(
            DaySchedule("wd", wakeMinute = 8 * 60, sleepMinute = 0, days = setOf(1, 2, 3, 4, 5)),
            DaySchedule("we", wakeMinute = 10 * 60 + 30, sleepMinute = 90, days = setOf(6, 7)),
        ),
        groups = listOf(Group("social", "Social", apps = setOf("com.instagram.android"))),
    )
    private val social get() = config.groups.single()

    // 2026-12-07 is a Monday.
    private fun at(text: String): Instant = LocalDateTime.parse(text).atZone(zone).toInstant()
    private fun status(text: String, cfg: Config = config) = WindowEngine.status(cfg, cfg.groups.single(), at(text), zone)

    @Test fun `locked in the first two hours after waking`() {
        val s = status("2026-12-07T09:00")
        assertEquals(at("2026-12-07T10:00"), s.lockedUntil)
    }

    @Test fun `wake time itself is locked, window end is not`() {
        assertTrue(status("2026-12-07T08:00").locked)
        assertFalse(status("2026-12-07T10:00").locked)
    }

    @Test fun `unlocked midday and reports the evening lock as next`() {
        val s = status("2026-12-07T13:00")
        assertNull(s.lockedUntil)
        assertEquals(at("2026-12-07T22:00"), s.nextLockAt)
    }

    @Test fun `evening window ends at midnight sleep`() {
        assertEquals(at("2026-12-08T00:00"), status("2026-12-07T23:59").lockedUntil)
        assertFalse(status("2026-12-08T00:30").locked)
    }

    @Test fun `weekend night past midnight belongs to the previous day`() {
        // Saturday 2026-12-12, sleep at 01:30 on Sunday: lock 23:30 Sat → 01:30 Sun.
        assertEquals(at("2026-12-13T01:30"), status("2026-12-13T00:45").lockedUntil)
        assertEquals(at("2026-12-13T01:30"), status("2026-12-12T23:30").lockedUntil)
        assertFalse(status("2026-12-13T01:30").locked)
    }

    @Test fun `friday night uses the weekday schedule`() {
        // Friday 2026-12-11, sleep 00:00 Sat: evening 22:00–00:00, Saturday morning from 10:30.
        assertTrue(status("2026-12-11T23:00").locked)
        val s = status("2026-12-12T08:00")
        assertFalse(s.locked)
        assertEquals(at("2026-12-12T10:30"), s.nextLockAt)
    }

    @Test fun `skipped morning day has no morning lock`() {
        val cfg = config.copy(groups = listOf(social.copy(morningDays = ALL_DAYS - 7)))
        assertFalse(status("2026-12-13T11:00", cfg).locked) // Sunday morning
        assertTrue(status("2026-12-13T23:45", cfg).locked) // Sunday evening still locked
    }

    @Test fun `zero minutes disables a window`() {
        val cfg = config.copy(groups = listOf(social.copy(eveningMinutes = 0)))
        assertFalse(status("2026-12-07T23:00", cfg).locked)
    }

    @Test fun `overlapping windows merge into a whole-day lock`() {
        val cfg = config.copy(groups = listOf(social.copy(morningMinutes = 10 * 60, eveningMinutes = 10 * 60)))
        assertEquals(at("2026-12-08T00:00"), status("2026-12-07T09:00", cfg).lockedUntil)
    }

    @Test fun `day without a schedule has no locks`() {
        val cfg = config.copy(schedules = config.schedules.take(1)) // weekdays only
        assertFalse(status("2026-12-12T11:00", cfg).locked)
        assertFalse(status("2026-12-13T00:30", cfg).locked)
    }

    @Test fun `sleep in the spring-forward gap resolves forward`() {
        // 2026-03-29 02:00 → 03:00 in Berlin. Saturday 28th sleeps at "02:30", which becomes 03:30.
        val cfg = config.copy(
            schedules = listOf(DaySchedule("x", wakeMinute = 10 * 60, sleepMinute = 150, days = ALL_DAYS)),
        )
        assertEquals(at("2026-03-29T03:30"), status("2026-03-29T01:00", cfg).lockedUntil)
    }

    @Test fun `next boundary is the earliest across groups`() {
        val other = Group("other", "Other", morningMinutes = 30, eveningMinutes = 0)
        val cfg = config.copy(groups = config.groups + other)
        assertEquals(at("2026-12-07T08:30"), WindowEngine.nextBoundary(cfg, at("2026-12-07T08:10"), zone))
        assertNull(WindowEngine.nextBoundary(config.copy(schedules = emptyList()), at("2026-12-07T08:10"), zone))
    }

    @Test fun `next boundary is the end of the current lock or the start of the next`() {
        assertEquals(at("2026-12-07T10:00"), WindowEngine.nextBoundary(config, at("2026-12-07T09:00"), zone))
        assertEquals(at("2026-12-07T22:00"), WindowEngine.nextBoundary(config, at("2026-12-07T12:00"), zone))
    }

    @Test fun `interval minus cuts out the overlap`() {
        val w = Interval(at("2026-12-07T08:00"), at("2026-12-07T10:00"))
        assertEquals(listOf(w), w - Interval(at("2026-12-07T10:00"), at("2026-12-07T11:00")))
        assertEquals(emptyList<Interval>(), w - Interval(at("2026-12-07T07:00"), at("2026-12-07T11:00")))
        assertEquals(
            listOf(Interval(at("2026-12-07T08:00"), at("2026-12-07T08:30")), Interval(at("2026-12-07T09:00"), at("2026-12-07T10:00"))),
            w - Interval(at("2026-12-07T08:30"), at("2026-12-07T09:00")),
        )
    }

    @Test fun `a pause starting mid-window ends the lock early`() {
        val pause = Interval(at("2026-12-07T09:00"), at("2026-12-08T00:00"))
        val s = WindowEngine.status(config, config.groups.single(), at("2026-12-07T08:30"), zone, listOf(pause))
        assertEquals(at("2026-12-07T09:00"), s.lockedUntil)
        assertEquals(at("2026-12-08T08:00"), WindowEngine.status(config, config.groups.single(), at("2026-12-07T12:00"), zone, listOf(pause)).nextLockAt)
    }
}
