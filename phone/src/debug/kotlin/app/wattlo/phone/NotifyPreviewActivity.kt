package app.wattlo.phone

import android.app.Activity
import android.os.Bundle
import app.wattlo.Notify
import app.wattlo.Schedule
import app.wattlo.Settings
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Debug builds only: posts a "schedule changed" notification without a fetch, for looking at its words.
 * `--es case more|less|moved|mixed|tomorrow|tomorrow_none`. The changes lie a little ahead of the current slot,
 * because what is already over does not count.
 */
class NotifyPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.setNotifyTodayChanged(this, true)
        Settings.setNotifyTomorrowNew(this, true)
        val now = ZonedDateTime.now(Schedule.ZONE)
        val today = now.toLocalDate()
        val cur = Schedule.slotOf(now)
        fun day(vararg off: IntRange) = IntArray(Schedule.SLOTS) { s -> if (off.any { s in it }) 1 else 0 }
        fun at(a: Int, b: Int) = (cur + a).coerceAtMost(Schedule.SLOTS - 1)..(cur + b).coerceAtMost(Schedule.SLOTS - 1)
        val none = mapOf<LocalDate, IntArray>(today to day())
        val (old, fresh) = when (intent.getStringExtra("case")) {
            "less" -> mapOf(today to day(at(2, 5))) to none
            "moved" -> mapOf(today to day(at(8, 9))) to mapOf(today to day(at(2, 3)))
            "mixed" -> mapOf(today to day(at(8, 11))) to mapOf(today to day(at(2, 5), at(13, 14)))
            "tomorrow" -> none to mapOf(today to day(), today.plusDays(1) to day(12..19, 28..31))
            "tomorrow_none" -> none to mapOf(today to day(), today.plusDays(1) to day())
            else -> none to mapOf(today to day(at(2, 5)))
        }
        Notify.onScheduleSaved(this, old, fresh)
        finish()
    }
}
