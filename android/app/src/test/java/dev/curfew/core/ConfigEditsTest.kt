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

    @Test fun `updateSchedule changes only the matching schedule`() {
        val c = config.updateSchedule("a") { it.copy(wakeMinute = 420) }
        assertEquals(420, c.schedules[0].wakeMinute)
        assertEquals(config.schedules[1], c.schedules[1])
        assertEquals(config, config.updateSchedule("missing") { it.copy(wakeMinute = 420) })
    }

    @Test fun `schedules are added and removed by id`() {
        val added = config.addSchedule(DaySchedule("c", 0, 60, emptySet()))
        assertEquals(listOf("a", "b", "c"), added.schedules.map { it.id })
        assertEquals(config, added.removeSchedule("c"))
    }

    @Test fun `updateGroup applies to the stored group, leaving the others alone`() {
        val c = Config(groups = listOf(Group("x", "X", apps = setOf("one")), Group("y", "Y")))
        val updated = c.updateGroup("x") { it.copy(apps = it.apps + "two") }
        assertEquals(setOf("one", "two"), updated.group("x")?.apps)
        assertEquals(c.group("y"), updated.group("y"))
        assertEquals(c, c.updateGroup("missing") { it.copy(name = "Z") })
    }

    @Test fun `groups are added and removed by id`() {
        val c = Config().addGroup(Group("x", "X")).addGroup(Group("y", "Y"))
        assertEquals(listOf("y"), c.removeGroup("x").groups.map { it.id })
    }
}
