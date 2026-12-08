package app.wattlo

import org.junit.Test
import org.junit.Assert.assertEquals

class SchedulePeriodsTest {
    @Test fun splitsDayIntoPowerAndOutage() {
        val f = BooleanArray(Schedule.SLOTS) { it in 10 until 16 || it >= 44 }
        assertEquals(
            listOf(
                Schedule.Period(0, 10, false), Schedule.Period(10, 16, true),
                Schedule.Period(16, 44, false), Schedule.Period(44, 48, true),
            ),
            Schedule.periods(f),
        )
    }

    @Test fun powerAllDayIsOnePeriod() {
        assertEquals(listOf(Schedule.Period(0, 48, false)), Schedule.periods(BooleanArray(Schedule.SLOTS)))
    }
}
