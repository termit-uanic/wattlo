package app.wattlo

import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleChangeKindTest {
    private fun d(added: List<Pair<Int, Int>>, removed: List<Pair<Int, Int>>) = ScheduleChanges.Diff(added, removed)

    @Test fun moreWhenOutagesGrow() {
        val x = d(listOf(28 to 32), listOf(40 to 42))
        assertEquals(2, ScheduleChanges.netSlots(x))
        assertEquals(ScheduleChanges.Kind.MORE, ScheduleChanges.kindOf(x))
    }

    @Test fun lessWhenOutagesShrink() {
        val x = d(emptyList(), listOf(40 to 44))
        assertEquals(-4, ScheduleChanges.netSlots(x))
        assertEquals(ScheduleChanges.Kind.LESS, ScheduleChanges.kindOf(x))
    }

    @Test fun movedWhenTheSameAmountMoves() {
        assertEquals(ScheduleChanges.Kind.MOVED, ScheduleChanges.kindOf(d(listOf(28 to 32), listOf(40 to 44))))
    }
}
