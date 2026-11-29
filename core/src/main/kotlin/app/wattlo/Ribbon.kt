package app.wattlo

import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Pure logic of the sliding schedule ribbon (watch tile and app, phone screen and widgets): which slots are shown,
 * what each of them is (over, today, tomorrow, unknown), where "now" and midnight fall, how long the tail for
 * tomorrow is, the periods of the day and its totals. The views only draw what this says.
 *
 * The window is [BEFORE] slots (3 h) behind the current one and [SLOTS] in all (15 h): the data shows that the schedule
 * for tomorrow appears about 2 hours before midnight, so a window much longer than half a day would show "tomorrow"
 * empty for most of the day.
 */
object Ribbon {
    const val BEFORE = 6
    const val SLOTS = 30

    /** The watch and the widgets look back further than ahead: 6 h behind the current slot, 9 h ahead (15 h in all). */
    const val WATCH_BEFORE = 12

    /** What a slot is: over (dark), still to come today, tomorrow (outlined in a capsule) or not known. */
    enum class Kind { PAST, TODAY, TOMORROW, UNKNOWN }

    data class Slot(val role: DialModel.Role, val kind: Kind)

    /**
     * [start] is the first slot of the window; [nowPos] is where "now" is in slot units from its left edge (the
     * current slot plus the part of it that has passed); [midnight] is the index of the first slot of tomorrow, or
     * -1 when midnight is not in the window; [todayStart] is the index of the first slot of today when the window
     * begins yesterday (after midnight the history reaches back into it), otherwise -1.
     */
    data class Window(
        val slots: List<Slot>, val start: ZonedDateTime, val nowPos: Float, val midnight: Int, val todayStart: Int = -1,
    ) {
        val tomorrowKnown: Boolean get() = slots.any { it.kind == Kind.TOMORROW }
    }

    fun isOff(role: DialModel.Role): Boolean = role == DialModel.Role.RED || role == DialModel.Role.AMBER

    private fun slotStart(t: ZonedDateTime): ZonedDateTime =
        t.withMinute(if (t.minute >= 30) 30 else 0).withSecond(0).withNano(0)

    private fun nowIn(now: ZonedDateTime) = (now.minute % 30 + now.second / 60f) / 30f

    /** [count] slots from [before] slots before the current one: the sliding window of the tile, the watch and the widgets. */
    fun sliding(
        days: Map<LocalDate, BooleanArray>, maybe: Map<LocalDate, BooleanArray>, yellowAsOutage: Boolean,
        now: ZonedDateTime, before: Int = BEFORE, count: Int = SLOTS,
    ): Window = build(days, maybe, yellowAsOutage, now, slotStart(now).minusMinutes(30L * before), before, count)

    /** The sliding window of the watch (tiles and app): [WATCH_BEFORE] slots behind, [extra] slots more at the end. */
    fun watch(
        days: Map<LocalDate, BooleanArray>, maybe: Map<LocalDate, BooleanArray>, yellowAsOutage: Boolean,
        now: ZonedDateTime, extra: Int = 0,
    ): Window = sliding(days, maybe, yellowAsOutage, now, WATCH_BEFORE, SLOTS + extra)

    /**
     * The whole day from 00:00 and a tail for tomorrow ([tailSlots] slots after midnight): the phone screen. "Now"
     * moves across it from left to right, the history of the day stays on its left.
     */
    fun dayWithTail(
        days: Map<LocalDate, BooleanArray>, maybe: Map<LocalDate, BooleanArray>, yellowAsOutage: Boolean, now: ZonedDateTime,
    ): Window {
        val midnight = now.toLocalDate().atStartOfDay(Schedule.ZONE)
        val before = (Duration.between(midnight, slotStart(now)).toMinutes() / 30).toInt().coerceAtLeast(0)
        return build(days, maybe, yellowAsOutage, now, midnight, before, Schedule.SLOTS + tailSlots(days, maybe, yellowAsOutage, now))
    }

    private fun build(
        days: Map<LocalDate, BooleanArray>, maybe: Map<LocalDate, BooleanArray>, yellow: Boolean,
        now: ZonedDateTime, start: ZonedDateTime, before: Int, count: Int,
    ): Window {
        val today = now.toLocalDate()
        val cur = slotStart(now)
        var midnight = -1
        var todayStart = -1
        val slots = List(count) { i ->
            val t = start.plusMinutes(30L * i)
            val d = t.toLocalDate()
            val role = DialModel.roleOf(days[d], maybe[d], Schedule.slotOf(t), yellow)
            if (midnight < 0 && d == today.plusDays(1)) midnight = i
            if (todayStart < 0 && i > 0 && d == today && start.toLocalDate() != today) todayStart = i
            val kind = when {
                t.isBefore(cur) -> Kind.PAST
                d == today -> Kind.TODAY
                d == today.plusDays(1) && role != DialModel.Role.NO_DATA -> Kind.TOMORROW
                else -> Kind.UNKNOWN
            }
            Slot(role, kind)
        }
        return Window(slots, start, before + nowIn(now), midnight, todayStart)
    }

    /**
     * Width of one dash on a tile, in dp: [FULL_SLOT_DP] unless the screen is so small that [count] dashes with the gaps
     * between them (inside the tile's padding, with a margin for the capsule and for the narrower chord of a round
     * screen) would not fit.
     */
    fun slotWidthDp(screenWidthDp: Int, count: Int = SLOTS, paddingDp: Float = 14f): Float {
        val room = screenWidthDp - 2 * paddingDp - EDGE_MARGIN_DP
        return ((room - (count - 1) * SLOT_GAP_DP) / count).coerceIn(MIN_SLOT_DP, FULL_SLOT_DP)
    }

    const val FULL_SLOT_DP = 5.2f
    const val MIN_SLOT_DP = 3.4f
    const val SLOT_GAP_DP = 1f
    private const val EDGE_MARGIN_DP = 12f

    /** Slots of tomorrow shown after midnight while there is no schedule for it yet: 3 hours of dashes. */
    const val STUB_SLOTS = 6
    private const val TAIL_MIN = 10
    private const val TAIL_MAX = 24

    /**
     * The tail for tomorrow: up to the second change of its schedule and an hour more (between 5 and 12 hours), or
     * [STUB_SLOTS] of dashes while it is not published.
     */
    fun tailSlots(
        days: Map<LocalDate, BooleanArray>, maybe: Map<LocalDate, BooleanArray>, yellowAsOutage: Boolean, now: ZonedDateTime,
    ): Int {
        val tomorrow = now.toLocalDate().plusDays(1)
        val flags = days[tomorrow] ?: return STUB_SLOTS
        val off = BooleanArray(Schedule.SLOTS) { isOff(DialModel.roleOf(flags, maybe[tomorrow], it, yellowAsOutage)) }
        var changes = 0
        var k = 1
        while (k < Schedule.SLOTS && changes < 2) {
            if (off[k] != off[k - 1]) changes++
            k++
        }
        return (k + 2).coerceIn(TAIL_MIN, TAIL_MAX)
    }

    /** A stretch of the day with the same state: [from] until [to] (slot numbers, [to] exclusive). */
    data class Period(val off: Boolean, val from: Int, val to: Int) {
        val minutes: Int get() = (to - from) * 30
    }

    /** The day as alternating periods without and with power; empty when the day is not known. */
    fun periods(flags: BooleanArray?, maybe: BooleanArray?, yellowAsOutage: Boolean): List<Period> {
        if (flags == null) return emptyList()
        val off = BooleanArray(Schedule.SLOTS) { isOff(DialModel.roleOf(flags, maybe, it, yellowAsOutage)) }
        val out = ArrayList<Period>()
        var i = 0
        while (i < Schedule.SLOTS) {
            var j = i
            while (j < Schedule.SLOTS && off[j] == off[i]) j++
            out += Period(off[i], i, j)
            i = j
        }
        return out
    }

    /** Minutes without power in a day: [past] before the current slot, [left] from it on, [all] together. */
    data class Totals(val past: Int, val left: Int) {
        val all: Int get() = past + left
    }

    fun totals(periods: List<Period>, curSlot: Int): Totals {
        var past = 0
        var left = 0
        for (p in periods) if (p.off) for (s in p.from until p.to) if (s < curSlot) past += 30 else left += 30
        return Totals(past, left)
    }

    /** "03:00–05:00" for each period that is an outage, for reading the day aloud and for lists ("24:00" ends the day). */
    fun outageRanges(periods: List<Period>): List<String> =
        periods.filter { it.off }.map { "${clock(it.from)}–${clock(it.to)}" }

    /** The time a slot boundary stands for: slot 0 is 00:00, slot 48 is "24:00". */
    fun clock(slot: Int): String = "%02d:%02d".format(slot / 2, slot % 2 * 30)
}
