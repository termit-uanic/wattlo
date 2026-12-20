package app.wattlo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chains of sources: a switched-off source stays in the code but is never asked. */
class RegionChainsTest {
    @Test fun bezsvitlaIsSwitchedOffAndNoRegionAsksIt() {
        assertFalse(Source.BEZSVITLA.enabled)
        for (r in Region.entries) {
            assertFalse(r.name, Source.BEZSVITLA in r.sources)
            assertTrue(r.name, r.sources.isNotEmpty())
        }
    }

    @Test fun theChainKeepsTheSwitchedOffSourceInItsPlace() {
        assertEquals(listOf(Source.WATTLO, Source.BEZSVITLA, Source.OE_DATA), Region.KHARKIV.chain)
        assertEquals(listOf(Source.WATTLO, Source.OE_DATA), Region.KHARKIV.sources)
    }

    @Test fun aRegionThatOnlyHadWattloAndBezsvitlaKeepsWattlo() {
        assertEquals(listOf(Source.WATTLO), Region.KIROVOHRAD.sources)
    }

    @Test fun ternopilQueuesThatNobodyPublishAreMarked() {
        assertEquals(setOf("7.2", "12.2"), Region.TERNOPIL.unpublished)
        assertTrue(Region.TERNOPIL.unpublished.all { it in Region.TERNOPIL.queues })
        assertTrue(Region.entries.filter { it != Region.TERNOPIL }.all { it.unpublished.isEmpty() })
    }
}
