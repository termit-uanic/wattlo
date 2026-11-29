package app.wattlo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Which days a fetch declares gone: it depends on the source that answered, not on the one that was chosen. */
class FetchMissingTest {
    private val today = LocalDate.of(2026, 11, 10)
    private val tomorrow = today.plusDays(1)
    private val day = IntArray(Schedule.SLOTS)

    @Test fun answeredByPoeWithoutTomorrow_keepsTheCachedTomorrow() {
        // WATTLO was chosen but failed; POE answered with today only because tomorrow was checked recently
        val asked = Source.POE.requested(today, hour = 20, withTomorrow = false)
        assertTrue(Fetcher.missingDays(asked, today, mapOf(today to day)).isEmpty())
    }

    @Test fun answeredByWattloWithoutTomorrow_dropsTomorrow() {
        val asked = Source.WATTLO.requested(today, hour = 20, withTomorrow = false)
        assertEquals(listOf(tomorrow), Fetcher.missingDays(asked, today, mapOf(today to day)))
    }

    @Test fun missingTodayIsNeverDeclaredGone() {
        val asked = Source.WATTLO.requested(today, hour = 20)
        assertEquals(listOf(tomorrow), Fetcher.missingDays(asked, today, emptyMap()))
    }

    @Test fun tomorrowThatCameIsNotMissing() {
        val asked = Source.WATTLO.requested(today, hour = 20)
        assertTrue(Fetcher.missingDays(asked, today, mapOf(today to day, tomorrow to day)).isEmpty())
    }
}
