package app.wattlo

import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RibbonTest {
    private val today = LocalDate.of(2026, 11, 24)
    private val tomorrow = today.plusDays(1)

    private fun flags(vararg ranges: IntRange) = BooleanArray(48).also { f -> ranges.forEach { r -> r.forEach { f[it] = true } } }
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 11, 24, h, m, 0, 0, Schedule.ZONE)

    // today: outages 03:00-05:00, 09:00-12:30, 15:00-18:00, 21:00-23:30; tomorrow: 04:00-07:00, 10:00-13:00
    private val t = flags(6..9, 18..24, 30..35, 42..46)
    private val m = flags(8..13, 20..25)
    private val both = mapOf(today to t, tomorrow to m)
    private val onlyToday = mapOf(today to t)
    private val noMaybe = emptyMap<LocalDate, BooleanArray>()

    @Test fun sliding_has30SlotsAndStartsThreeHoursBack() {
        val w = Ribbon.sliding(both, noMaybe, true, at(11, 0))
        assertEquals(Ribbon.SLOTS, w.slots.size)
        assertEquals(at(8, 0), w.start)
        assertEquals(6f, w.nowPos, 0.001f)
        assertEquals(List(6) { Ribbon.Kind.PAST }, w.slots.take(6).map { it.kind })
        assertEquals(Ribbon.Kind.TODAY, w.slots[6].kind)
    }

    @Test fun sliding_nowMovesInsideTheCurrentSlot() {
        assertEquals(6f + 20 / 30f, Ribbon.sliding(both, noMaybe, true, at(11, 20)).nowPos, 0.001f)
        assertEquals(6f, Ribbon.sliding(both, noMaybe, true, at(11, 30)).nowPos, 0.001f) // the next slot started: the window slid
    }

    @Test fun sliding_midMorningMidnightIsNotInTheWindow() {
        val w = Ribbon.sliding(both, noMaybe, true, at(8, 0)) // 05:00 - 20:00
        assertEquals(-1, w.midnight)
        assertFalse(w.tomorrowKnown)
    }

    @Test fun sliding_inTheEveningMidnightAndTomorrowAreInTheWindow() {
        val w = Ribbon.sliding(both, noMaybe, true, at(21, 10)) // 18:00 - 09:00: slot 36 is the first
        assertEquals(12, w.midnight)
        assertEquals(Ribbon.Kind.TODAY, w.slots[11].kind)
        assertEquals(Ribbon.Kind.TOMORROW, w.slots[12].kind)
        assertTrue(w.tomorrowKnown)
        assertEquals(DialModel.Role.GREEN, w.slots[12].role) // tomorrow 00:00 has power
    }

    @Test fun sliding_tomorrowWithoutAScheduleIsUnknown() {
        val w = Ribbon.sliding(onlyToday, noMaybe, true, at(21, 10))
        assertEquals(12, w.midnight)
        assertEquals(Ribbon.Kind.UNKNOWN, w.slots[12].kind)
        assertEquals(DialModel.Role.NO_DATA, w.slots[12].role)
        assertFalse(w.tomorrowKnown)
    }

    @Test fun sliding_afterMidnightYesterdayIsHistory() {
        val w = Ribbon.sliding(both, noMaybe, true, at(0, 30)) // starts at 21:30 yesterday
        assertEquals(Ribbon.Kind.PAST, w.slots[0].kind)
        assertEquals(DialModel.Role.NO_DATA, w.slots[0].role) // yesterday is not in the cache
        assertEquals(Ribbon.Kind.TODAY, w.slots[6].kind)
        assertEquals(-1, w.midnight)
    }

    @Test fun dayWithTail_startsAtMidnightAndNowMovesRight() {
        val w = Ribbon.dayWithTail(both, noMaybe, true, at(15, 30))
        assertEquals(at(0, 0), w.start)
        assertEquals(31f, w.nowPos, 0.001f)
        assertEquals(48, w.midnight)
        assertEquals(Ribbon.Kind.PAST, w.slots[30].kind)
        assertEquals(Ribbon.Kind.TODAY, w.slots[31].kind)
        assertEquals(Ribbon.Kind.TOMORROW, w.slots[48].kind)
    }

    @Test fun dayWithTail_justAfterMidnightHasNoHistoryYet() {
        val w = Ribbon.dayWithTail(both, noMaybe, true, at(0, 30))
        assertEquals(1f, w.nowPos, 0.001f)
        assertEquals(Ribbon.Kind.PAST, w.slots[0].kind)
        assertEquals(Ribbon.Kind.TODAY, w.slots[1].kind)
    }

    @Test fun tail_isAStubWhileTomorrowIsNotPublished() {
        assertEquals(Ribbon.STUB_SLOTS, Ribbon.tailSlots(onlyToday, noMaybe, true, at(12, 0)))
        assertEquals(48 + Ribbon.STUB_SLOTS, Ribbon.dayWithTail(onlyToday, noMaybe, true, at(12, 0)).slots.size)
    }

    @Test fun tail_endsAnHourAfterTheSecondChangeOfTomorrow() {
        // tomorrow: power until 04:00 (slot 8), outage until 07:00 (slot 14): the second change is slot 14, so 14 + 3
        assertEquals(17, Ribbon.tailSlots(both, noMaybe, true, at(22, 0)))
    }

    @Test fun tail_hasAMinimumAndAMaximum() {
        val early = mapOf(tomorrow to flags(1..1)) // changes at slots 1 and 2: 2 + 3 = 5, but at least 10
        assertEquals(10, Ribbon.tailSlots(early, noMaybe, true, at(22, 0)))
        val calm = mapOf(tomorrow to BooleanArray(48)) // no change at all: the whole day, at most 24
        assertEquals(24, Ribbon.tailSlots(calm, noMaybe, true, at(22, 0)))
    }

    @Test fun periods_alternateAndCoverTheDay() {
        val p = Ribbon.periods(t, null, true)
        assertEquals(listOf(false, true, false, true, false, true, false, true, false), p.map { it.off })
        assertEquals(0, p.first().from)
        assertEquals(48, p.last().to)
        assertEquals(48, p.sumOf { it.to - it.from })
        assertEquals(Ribbon.Period(true, 6, 10), p[1])
        assertEquals(120, p[1].minutes)
    }

    @Test fun periods_yellowSlotsFollowTheSetting() {
        val maybe = BooleanArray(48).also { it[10] = true }       // 05:00 is a switching slot after the outage
        assertEquals(Ribbon.Period(true, 6, 11), Ribbon.periods(t, maybe, true)[1])
        assertEquals(Ribbon.Period(true, 6, 10), Ribbon.periods(t, maybe, false)[1])
    }

    @Test fun periods_anUnknownDayHasNone() = assertTrue(Ribbon.periods(null, null, true).isEmpty())

    @Test fun totals_splitTheOutagesAtTheCurrentSlot() {
        // outages: slots 6-9 (2 h), 18-24 (3.5 h), 30-35 (3 h), 42-46 (2.5 h): 11 h in all
        val p = Ribbon.periods(t, null, true)
        assertEquals(Ribbon.Totals(0, 660), Ribbon.totals(p, 0))
        // at 12:00 (slot 24) 03:00-05:00 and 09:00-12:00 are over; slot 24 itself is still ahead
        assertEquals(Ribbon.Totals(300, 360), Ribbon.totals(p, 24))
        assertEquals(660, Ribbon.totals(p, 24).all)
        assertEquals(Ribbon.Totals(660, 0), Ribbon.totals(p, 48))
    }

    @Test fun sliding_afterMidnightTellsWhereTodayStarts() {
        val w = Ribbon.sliding(both, noMaybe, true, at(0, 30))
        assertEquals(5, w.todayStart) // 21:30 22:00 22:30 23:00 23:30, then 00:00
        assertEquals(-1, Ribbon.sliding(both, noMaybe, true, at(11, 0)).todayStart)
    }

    @Test fun outageRanges_listTheOutagesOnly() {
        assertEquals(listOf("03:00–05:00", "09:00–12:30", "15:00–18:00", "21:00–23:30"), Ribbon.outageRanges(Ribbon.periods(t, null, true)))
        assertEquals(listOf("20:00–24:00"), Ribbon.outageRanges(Ribbon.periods(flags(40..47), null, true)))
        assertTrue(Ribbon.outageRanges(Ribbon.periods(BooleanArray(48), null, true)).isEmpty())
    }

    @Test fun periodsAndChangesAgreeWithTheYellowSetting() {
        // 18:00-21:00 outage, then a switching (yellow) half hour; "yellow means outage" moves only the end of the outage
        val raw = IntArray(48).also { for (i in 36..41) it[i] = 1; it[42] = 2 }
        val maybe = BooleanArray(48) { raw[it] == 2 }
        for (yellow in listOf(true, false)) {
            val flags = Store.flagsOf(mapOf(today to raw), yellow)
            val now = at(15, 0)
            val periods = Ribbon.periods(flags.getValue(today), maybe, yellow)
            val fromPeriods = periods.drop(1).map { it.from }.filter { it > Schedule.slotOf(now) }
            val fromChanges = Schedule.changes(flags, now).map { Schedule.slotOf(it) }
            assertEquals("yellow=$yellow", fromPeriods, fromChanges)
            val outage = periods.first { it.off }
            assertEquals("yellow=$yellow", if (yellow) 7 else 6, outage.to - outage.from)
        }
    }

    @Test fun slotWidthDp_isFullOnABigScreenAndShrinksOnASmallOne() {
        assertEquals(Ribbon.FULL_SLOT_DP, Ribbon.slotWidthDp(240), 0.001f)
        val small = Ribbon.slotWidthDp(192)
        assertTrue(small < Ribbon.FULL_SLOT_DP && small >= Ribbon.MIN_SLOT_DP)
        assertTrue(Ribbon.SLOTS * small + (Ribbon.SLOTS - 1) * Ribbon.SLOT_GAP_DP <= 192 - 2 * 14f) // fits inside the padding
        assertEquals(Ribbon.MIN_SLOT_DP, Ribbon.slotWidthDp(100), 0.001f)
    }
}
