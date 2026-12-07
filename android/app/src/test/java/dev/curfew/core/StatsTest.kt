package dev.curfew.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class StatsTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(text: String): Instant = LocalDateTime.parse(text).atZone(zone).toInstant()
    private fun clock(text: String) = Clock(at(text), zone, 0, 1)
    private fun block(text: String, group: String = "social", target: String = "com.instagram.android") =
        Event(at(text), EventType.BLOCKED_APP, group, target)

    // 2026-12-09 is a Wednesday.
    private val now = clock("2026-12-09T21:30")
    private val installed = at("2026-12-01T12:00")

    @Test fun `counts today's attempts by group and target`() {
        val events = listOf(
            block("2026-12-08T22:10"),
            block("2026-12-09T08:05"),
            block("2026-12-09T08:07", target = "com.twitter.android"),
            Event(at("2026-12-09T09:00"), EventType.BLOCKED_SITE, "social", "x.com"),
            block("2026-12-09T09:30", group = "video", target = "com.google.android.youtube"),
        )
        val s = StatsCalculator.compute(events, emptyList(), now, installed)
        assertEquals(4, s.blockedToday)
        assertEquals(listOf("social" to 3, "video" to 1), s.blockedTodayByGroup)
        assertEquals(4, s.blockedTodayByTarget.size)
    }

    @Test fun `counts unlocks today, this week, this month and overall`() {
        val history = listOf("2026-11-30T09:00", "2026-12-06T09:00", "2026-12-07T09:00", "2026-12-09T08:00").map { at(it).toEpochMilli() }
        val s = StatsCalculator.compute(emptyList(), history, now, installed)
        assertEquals(1, s.unlocksToday)
        assertEquals(2, s.unlocksThisWeek) // Monday 7th and today
        assertEquals(3, s.unlocksThisMonth)
        assertEquals(4, s.unlocksAll)
    }

    @Test fun `bank mode is counted on its own, not as an attempt or tampering`() {
        val events = listOf(
            Event(at("2026-12-06T10:00"), EventType.BANK_MODE),
            Event(at("2026-12-08T10:00"), EventType.BANK_MODE),
            Event(at("2026-12-09T10:00"), EventType.BANK_MODE),
        )
        val s = StatsCalculator.compute(events, emptyList(), now, installed)
        assertEquals(2, s.bankModeThisWeek)
        assertEquals(0, s.blockedToday)
        assertEquals(0, s.attemptsByHour.sum())
        assertEquals(emptyList<Event>(), s.tamper)
        assertEquals(9, s.streakDays)
    }

    @Test fun `streak counts clean days back to the last unlock or tamper event`() {
        val tamper = Event(at("2026-12-06T23:00"), EventType.CLOCK_CHANGED)
        assertEquals(3, StatsCalculator.compute(listOf(tamper), emptyList(), now, installed).streakDays) // 7th, 8th, 9th
        val unlockToday = listOf(at("2026-12-09T08:00").toEpochMilli())
        assertEquals(0, StatsCalculator.compute(emptyList(), unlockToday, now, installed).streakDays)
    }

    @Test fun `streak can't be longer than the time since install`() {
        assertEquals(9, StatsCalculator.compute(emptyList(), emptyList(), now, installed).streakDays) // 1st to 9th
    }

    @Test fun `attempts by hour cover the chosen number of days`() {
        val events = listOf(block("2026-12-02T22:15"), block("2026-12-03T22:45"), block("2026-12-09T08:05"))
        val week = StatsCalculator.compute(events, emptyList(), now, installed, hourDays = 7)
        assertEquals(1, week.attemptsByHour[22]) // the 2nd is outside the last 7 days
        assertEquals(1, week.attemptsByHour[8])
        assertEquals(2, StatsCalculator.compute(events, emptyList(), now, installed, hourDays = 30).attemptsByHour[22])
    }

    @Test fun `the tamper log is newest first and excludes blocks`() {
        val events = listOf(
            Event(at("2026-12-08T22:00"), EventType.SETTINGS_PAGE_BLOCKED, null, "settings"),
            block("2026-12-09T08:00"),
            Event(at("2026-12-09T08:30"), EventType.BLOCKING_SWITCHED_OFF),
        )
        val s = StatsCalculator.compute(events, emptyList(), now, installed)
        assertEquals(listOf(EventType.BLOCKING_SWITCHED_OFF, EventType.SETTINGS_PAGE_BLOCKED), s.tamper.map { it.type })
    }

    @Test fun `events round-trip through a log line`() {
        val e = Event(at("2026-12-09T08:00"), EventType.BLOCKED_SITE, "social", "x.com")
        assertEquals(e, Event.parse(e.toLine()))
        val bare = Event(at("2026-12-09T08:00"), EventType.ADMIN_DEACTIVATED)
        assertEquals(bare, Event.parse(bare.toLine()))
        assertNull(Event.parse("12345\tSOMETHING_NEW\t\t"))
        assertNull(Event.parse("garbage"))
        assertEquals("a b", Event.parse(Event(e.at, e.type, "a\tb", null).toLine())?.groupId)
    }
}
