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

    @Test fun `the evening lock runs through the night into the morning lock`() {
        // Monday 22:00 until Tuesday 08:00 wake + 2 h.
        assertEquals(at("2026-12-08T10:00"), status("2026-12-07T23:59").lockedUntil)
        assertEquals(at("2026-12-08T10:00"), status("2026-12-08T02:00").lockedUntil)
        assertTrue(status("2026-12-08T07:59").locked)
    }

    @Test fun `weekend night past midnight belongs to the previous day`() {
        // Saturday 2026-12-12, sleep at 01:30 on Sunday: lock 23:30 Sat until Sunday 10:30 + 2 h.
        assertEquals(at("2026-12-13T12:30"), status("2026-12-12T23:30").lockedUntil)
        assertEquals(at("2026-12-13T12:30"), status("2026-12-13T04:00").lockedUntil)
        assertFalse(status("2026-12-13T12:30").locked)
    }

    @Test fun `friday night runs until saturday's wake time`() {
        // Friday 2026-12-11: evening from 22:00, then the night, then Saturday morning 10:30–12:30.
        assertEquals(at("2026-12-12T12:30"), status("2026-12-11T23:00").lockedUntil)
        assertTrue(status("2026-12-12T08:00").locked)
    }

    @Test fun `skipped morning day still has the night lock until wake`() {
        val cfg = config.copy(groups = listOf(social.copy(morningDays = ALL_DAYS - 7)))
        assertEquals(at("2026-12-13T10:30"), status("2026-12-13T03:00", cfg).lockedUntil) // Saturday night
        assertFalse(status("2026-12-13T11:00", cfg).locked) // Sunday morning
        assertTrue(status("2026-12-13T23:45", cfg).locked) // Sunday evening still locked
    }

    @Test fun `skipped evening day leaves the night free`() {
        val cfg = config.copy(groups = listOf(social.copy(eveningDays = ALL_DAYS - 5)))
        assertFalse(status("2026-12-11T23:00", cfg).locked) // Friday evening
        assertFalse(status("2026-12-12T03:00", cfg).locked) // Friday night
        assertEquals(at("2026-12-12T10:30"), status("2026-12-12T03:00", cfg).nextLockAt)
    }

    @Test fun `zero minutes disables a window`() {
        val cfg = config.copy(groups = listOf(social.copy(eveningMinutes = 0)))
        assertFalse(status("2026-12-07T23:00", cfg).locked)
        assertFalse(status("2026-12-08T03:00", cfg).locked)
    }

    @Test fun `a night before a day without a schedule ends at sleep`() {
        val cfg = config.copy(schedules = config.schedules.take(1)) // weekdays only
        assertEquals(at("2026-12-12T00:00"), status("2026-12-11T23:00", cfg).lockedUntil) // Friday
        assertFalse(status("2026-12-12T11:00", cfg).locked)
        assertFalse(status("2026-12-13T00:30", cfg).locked)
    }

    @Test fun `sleep in the spring-forward gap resolves forward`() {
        // 2026-03-29 02:00 → 03:00 in Berlin. Saturday 28th sleeps at "02:30", which becomes 03:30.
        val cfg = config.copy(
            schedules = listOf(DaySchedule("x", wakeMinute = 10 * 60, sleepMinute = 150, days = ALL_DAYS)),
        )
        // The night runs on until Sunday's wake at 10:00, plus the morning's 2 h.
        assertEquals(at("2026-03-29T12:00"), status("2026-03-29T01:00", cfg).lockedUntil)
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
        // The pause covers Monday; the night lock carries on from midnight.
        assertEquals(at("2026-12-08T00:00"), WindowEngine.status(config, config.groups.single(), at("2026-12-07T12:00"), zone, listOf(pause)).nextLockAt)
    }
}
