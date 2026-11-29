package app.wattlo

import org.junit.Assert.assertEquals
import org.junit.Test

class NotifyAlarmTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    @Test fun anExactAlarmIsOnTime() = assertEquals(now + 15 * minute, Notify.alarmTime(now + 15 * minute, now, exact = true))

    @Test fun anInexactAlarmIsSetEarlyBecauseItMayComeLate() =
        assertEquals(now + 10 * minute, Notify.alarmTime(now + 15 * minute, now, exact = false))

    @Test fun anInexactAlarmIsNeverSetInThePast() =
        assertEquals(now, Notify.alarmTime(now + 2 * minute, now, exact = false))
}
