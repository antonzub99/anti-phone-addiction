package dev.curfew.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ConfigEditsTest {

    private val config = Config(
        schedules = listOf(
            DaySchedule("a", 480, 0, setOf(1, 2, 3, 4, 5)),
            DaySchedule("b", 600, 60, setOf(6, 7)),
        ),
    )

    @Test fun `turning a day on moves it from the other schedule`() {
        val c = config.toggleScheduleDay("b", 5)
        assertEquals(setOf(1, 2, 3, 4), c.schedules[0].days)
        assertEquals(setOf(5, 6, 7), c.schedules[1].days)
    }

    @Test fun `turning a day off leaves it unscheduled`() {
        val c = config.toggleScheduleDay("a", 1)
        assertEquals(setOf(2, 3, 4, 5), c.schedules[0].days)
        assertEquals(setOf(1), c.unscheduledDays)
    }

    @Test fun `withSchedule replaces by id or appends`() {
        val replaced = config.withSchedule(DaySchedule("a", 420, 0, setOf(1)))
        assertEquals(420, replaced.schedules[0].wakeMinute)
        assertEquals(2, replaced.schedules.size)
        assertEquals(3, config.withSchedule(DaySchedule("c", 0, 60, emptySet())).schedules.size)
    }
}
