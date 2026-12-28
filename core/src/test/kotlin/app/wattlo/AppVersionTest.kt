package app.wattlo

import org.junit.Assert.assertEquals
import org.junit.Test

class AppVersionTest {
    @Test
    fun theBuildIsTheLastTwoDigitsOfTheVersionCode() {
        assertEquals("1.2.0 (21)", AppVersion.format("1.2.0", 101020021L))
        assertEquals("1.2.0 (7)", AppVersion.format("1.2.0", 201020007L))
    }
}
