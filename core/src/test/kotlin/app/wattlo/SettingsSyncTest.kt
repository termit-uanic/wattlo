package app.wattlo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSyncTest {
    private val ok = Settings.Synced("POE", "4.1", false, 15, 5, 22, 7, true, true)

    @Test fun sanitized_keepsValidValues() = assertEquals(ok, ok.sanitized())

    @Test fun sanitized_fallsBackOnUnknownSourceAndQueue() {
        val s = ok.copy(source = "nope", queue = "9.9").sanitized()
        assertEquals(Region.POLTAVA.sources.first().name, s.source) // an unknown source: the first of the region
        assertEquals(Settings.DEFAULT_QUEUE, s.queue)
    }

    @Test fun defaultQueueIsOneOfTheQueues() = org.junit.Assert.assertTrue(Settings.DEFAULT_QUEUE in Settings.QUEUES)

    @Test fun sanitized_ringsAreOneOrTwo() {
        val s = ok.copy(tileRings = 7, wearAppRings = 0).sanitized()
        assertEquals(1, s.tileRings)
        assertEquals(1, s.wearAppRings)
        assertEquals(2, ok.copy(tileRings = 2, wearAppRings = 2).sanitized().tileRings)
    }

    @Test fun sanitized_clampsNumbers() {
        val s = ok.copy(notifyOff = -5, notifyOn = -1, quietFrom = 30, quietTo = -2).sanitized()
        assertEquals(0, s.notifyOff)
        assertEquals(0, s.notifyOn)
        assertEquals(23, s.quietFrom)
        assertEquals(0, s.quietTo)
    }

    @Test fun sanitized_mainLabelIsTrimmedAndShortened() {
        assertEquals("home", ok.copy(mainLabel = "  home ").sanitized().mainLabel)
        val long = "x".repeat(Settings.MAX_LABEL + 10)
        assertEquals(Settings.MAX_LABEL, ok.copy(mainLabel = long).sanitized().mainLabel.length)
        assertEquals("", ok.sanitized().mainLabel) // an older device sends none
    }

    @Test fun sanitized_wearAppViewMustBeOneOfTheWatchViews() {
        assertEquals(AppView.LINE.name, ok.copy(wearAppView = "LINE").sanitized().wearAppView)
        assertEquals(AppView.RING.name, ok.copy(wearAppView = "TIMELINE").sanitized().wearAppView)
        assertEquals(AppView.RING.name, ok.copy(wearAppView = "junk").sanitized().wearAppView)
    }

    @Test fun sanitized_noRegionMeansPoltava() = assertEquals(Region.POLTAVA.name, ok.sanitized().region)

    @Test fun sanitized_unknownRegionFallsBackToPoltava() = assertEquals(Region.POLTAVA.name, ok.copy(region = "MARS").sanitized().region)

    @Test fun sanitized_queueIsCheckedAgainstTheRegion() {
        val kyiv = ok.copy(region = Region.KYIV.name, source = Source.BEZSVITLA.name, queue = "42.1").sanitized()
        assertEquals("42.1", kyiv.queue)
        // 42.1 is a Kyiv sub-queue, there is no such queue in the Poltava region
        assertEquals(Settings.DEFAULT_QUEUE, ok.copy(queue = "42.1").sanitized().queue)
        // and 3.2 is no queue of Kyiv
        assertEquals(Settings.DEFAULT_QUEUE, kyiv.copy(queue = "3.2").sanitized().queue)
    }

    @Test fun sanitized_sourceIsCheckedAgainstTheRegion() {
        // poe.pl.ua has the schedule of its own region only
        assertEquals(Region.KHARKIV.sources.first().name, ok.copy(region = Region.KHARKIV.name, source = Source.POE.name).sanitized().source)
        assertEquals(Source.POE.name, ok.copy(source = Source.POE.name).sanitized().source)
        // a source that is gone (energy-ua.info) falls back to the region's own
        assertEquals(Region.POLTAVA.sources.first().name, ok.copy(source = "ENERGY_UA").sanitized().source)
    }

    @Test fun regions_haveQueuesAndSources() {
        for (r in Region.entries) {
            assertTrue(r.name, r.sources.isNotEmpty() && r.queues.isNotEmpty())
            assertTrue(r.name, r.defaultQueue in r.queues)
        }
        assertEquals(60, Region.KYIV.queues.size)
        assertEquals(12, Region.KHARKIV.queues.size)
        assertTrue("60.1" in Region.ALL_QUEUES)
        assertEquals(23, Region.entries.size)
        // every JSON source of a region has what it needs to be asked
        for (r in Region.entries) {
            if (Source.YASNO in r.sources) assertTrue(r.name, r.yasno != null)
            if (r.sources.any { it in listOf(Source.DTEK_DATA, Source.OE_DATA, Source.VOE_DATA) }) assertTrue(r.name, r.dataFile != null)
            // the site with all the regions is always there, except Dnipro and CEK: its page mixes the two operators under the same queue names
            if (r != Region.DNIPRO_CEK && r != Region.DNIPRO) assertTrue(r.name, Source.BEZSVITLA in r.sources)
        }
        assertEquals(Region.entries.size, Region.entries.map { it.slug }.toSet().size)
        assertEquals(14, Region.TERNOPIL.queues.size)
        assertTrue("12.2" in Region.ALL_QUEUES)
        // Chernivtsi has groups "1".."12": the default is its own first one, not "1.1"
        assertEquals("1", Region.CHERNIVTSI.defaultQueue)
        assertEquals("1", ok.copy(region = Region.CHERNIVTSI.name, source = Source.BEZSVITLA.name, queue = "1.1").sanitized().queue)
        assertEquals("12.2", ok.copy(region = Region.TERNOPIL.name, source = Source.BEZSVITLA.name, queue = "12.2").sanitized().queue)
    }

    @Test fun dnipro_hasTwoOperators() {
        assertEquals(18, Region.DNIPRO.queues.size)
        assertEquals("18.1", Region.DNIPRO.queues.last())
        assertEquals(12, Region.DNIPRO_CEK.queues.size)
        assertEquals(3 to 301, Region.DNIPRO.yasno)
        assertEquals(3 to 303, Region.DNIPRO_CEK.yasno)
    }

    @Test fun dnipro_oldQueuesMoveToTheirOperator() {
        // X.2 exists only at CEK, X.1 stays with DnEM, other regions are not touched
        assertEquals(Region.DNIPRO_CEK to "3.2", Region.migrated(Region.DNIPRO, "3.2"))
        assertEquals(Region.DNIPRO to "3.1", Region.migrated(Region.DNIPRO, "3.1"))
        assertEquals(Region.DNIPRO to "17.1", Region.migrated(Region.DNIPRO, "17.1"))
        assertEquals(Region.LVIV to "3.2", Region.migrated(Region.LVIV, "3.2"))
        // a device with an older version syncs DNIPRO + 5.2
        val s = ok.copy(region = Region.DNIPRO.name, source = Source.YASNO.name, queue = "5.2").sanitized()
        assertEquals(Region.DNIPRO_CEK.name, s.region)
        assertEquals("5.2", s.queue)
        assertEquals(Source.YASNO.name, s.source)
        assertEquals("12.1", ok.copy(region = Region.DNIPRO.name, source = Source.YASNO.name, queue = "12.1").sanitized().queue)
    }

    @Test fun publishStamp_isOlderThanAnyRealChangeButNewerThanNeverChanged() {
        val stamp = Settings.publishStamp(0L)
        assertTrue(stamp > 0L)                          // a phone that was never changed (stamp 0) takes the watch's options
        assertTrue(stamp < 1_700_000_000_000L)          // a phone that was ever changed keeps its own settings
    }

    @Test fun publishStamp_keepsTheStampOfADeviceThatHasOne() = assertEquals(1_800_000_000_000L, Settings.publishStamp(1_800_000_000_000L))
}
