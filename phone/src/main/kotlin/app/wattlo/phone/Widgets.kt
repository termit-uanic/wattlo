package app.wattlo.phone

import androidx.core.content.edit
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import app.wattlo.Extra
import app.wattlo.Fmt
import app.wattlo.Palette
import app.wattlo.Refresh
import app.wattlo.Schedule
import app.wattlo.Settings
import app.wattlo.Store
import app.wattlo.Ribbon
import app.wattlo.RibbonPainter
import app.wattlo.RibbonStyle
import app.wattlo.RibbonText
import app.wattlo.core.R as CoreR
import java.time.Duration
import java.time.ZonedDateTime

/**
 * Three home-screen widgets: a compact status, a status with the day ring, and today with tomorrow (more below).
 * The pictures of the widgets in the launcher's list are static files: when a widget changes, run
 * store/render_widget_previews.py and commit them (see the docstring there).
 */
class SmallWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.update(c, m, this::class.java, ids)
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) =
        Widgets.update(c, m, this::class.java, intArrayOf(id))
    override fun onEnabled(c: Context) = Widgets.updateAll(c)
    override fun onDisabled(c: Context) = Widgets.updateAll(c)
    override fun onDeleted(c: Context, ids: IntArray) = Widgets.forget(c, ids)
}

class MediumWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.update(c, m, this::class.java, ids)
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) =
        Widgets.update(c, m, this::class.java, intArrayOf(id))
    override fun onEnabled(c: Context) = Widgets.updateAll(c)
    override fun onDisabled(c: Context) = Widgets.updateAll(c)
    override fun onDeleted(c: Context, ids: IntArray) = Widgets.forget(c, ids)
}

class LargeWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.update(c, m, this::class.java, ids)
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) =
        Widgets.update(c, m, this::class.java, intArrayOf(id))
    override fun onEnabled(c: Context) = Widgets.updateAll(c)
    override fun onDisabled(c: Context) = Widgets.updateAll(c)
    override fun onDeleted(c: Context, ids: IntArray) = Widgets.forget(c, ids)
}

/** The providers of the newer 4x4 layouts share their behaviour. */
abstract class WidgetProviderBase : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.update(c, m, this::class.java, ids)
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) =
        Widgets.update(c, m, this::class.java, intArrayOf(id))
    override fun onEnabled(c: Context) = Widgets.updateAll(c)
    override fun onDisabled(c: Context) = Widgets.updateAll(c)
    override fun onDeleted(c: Context, ids: IntArray) = Widgets.forget(c, ids)
}

/** Ring and today's outages side by side, tomorrow as a thin strip underneath (it takes little room while it is unknown). */
class TodayWidget : WidgetProviderBase()

/** A 4x2 widget: two 24-hour bars (today, tomorrow) and the next changes (more of them when it is made taller). */
class BarsWidget : WidgetProviderBase()

/** The ring of today and the upcoming changes, across midnight. */
class EventsWidget : WidgetProviderBase()

/** 4x1: the state and one ribbon (15 h, tomorrow in a capsule). */
class RibbonStripWidget : WidgetProviderBase()

/** 4x4: the ribbon, the day in words (periods, the over ones dark) and the next changes. */
class HorizonWidget : WidgetProviderBase()

/** 2x2: the radar ring, now at the top, with the state and the countdown in its middle. */
class RadarWidget : WidgetProviderBase()

/** 1x1: the state, the time left to the change and when it comes. */
class CountdownWidget : WidgetProviderBase()

/** 1x1: the top half in the colour of the state with the time left, the bottom half what comes next. */
class NextWidget : WidgetProviderBase()

/** 1x1: a ring that shrinks while the current period runs out. */
class PeriodWidget : WidgetProviderBase()

/** 1x1: the clock time of the next change in big digits. */
class ChangeTimeWidget : WidgetProviderBase()

/** The minute tick: redraws the widgets so that the countdown is always right, and plans the next tick. */
class WidgetTickReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        // Drawing the rings and bars takes a while: not on the main thread. goAsync keeps the process until done.
        val pending = goAsync()
        val app = c.applicationContext
        kotlin.concurrent.thread(name = "widget-tick") {
            try {
                Widgets.updateAll(app)
                Refresh.ifStale(app) // a widget is for fresh information: do not wait for the periodic job if it is late
            } finally {
                pending.finish()
            }
        }
    }
}

object Widgets {
    const val BG_DARK = "dark"
    const val BG_STATE = "state"
    const val BG_CLEAR = "clear"

    private fun prefs(c: Context) = c.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    /** The extra queue a widget shows; null is the main queue (also when the chosen queue is no longer an extra one). */
    fun queueOf(c: Context, id: Int): String? =
        prefs(c).getString("q_$id", null)?.takeIf { it in Settings.extraQueues(c) }

    fun bgOf(c: Context, id: Int): String = prefs(c).getString("bg_$id", null) ?: BG_DARK

    /** How opaque the background is, 0..100 percent (100 = as drawn); it does not touch the text. */
    fun opacityOf(c: Context, id: Int): Int = prefs(c).getInt("a_$id", 100).coerceIn(0, 100)

    const val AS_APP = "app"

    /** The ring of a widget: the number of rings and the hour numbers, unless the widget has its own choice. */
    class RingConfig(val rings: Int, val labels: RingLabels)

    /** Stored choices: [ringsSetting] is "app", "1" or "2"; [labelsSetting] is "app", "both", "outer", "current" or "none". */
    fun ringsSettingOf(c: Context, id: Int): String = prefs(c).getString("r_$id", null) ?: AS_APP
    fun labelsSettingOf(c: Context, id: Int): String = prefs(c).getString("l_$id", null) ?: AS_APP

    fun ringConfig(c: Context, id: Int) = RingConfig(
        resolveRings(ringsSettingOf(c, id), Settings.appRings(c)),
        resolveLabels(labelsSettingOf(c, id), Settings.appInnerLabels(c))
    )

    /** "As in the app" takes the phone's own setting. */
    internal fun resolveRings(setting: String, appRings: Int): Int = when (setting) { "1" -> 1; "2" -> 2; else -> appRings }

    internal fun resolveLabels(setting: String, appInnerLabels: Boolean): RingLabels = when (setting) {
        "both" -> RingLabels.BOTH
        "outer" -> RingLabels.OUTER
        "current" -> RingLabels.CURRENT
        "none" -> RingLabels.NONE
        else -> if (appInnerLabels) RingLabels.BOTH else RingLabels.OUTER
    }

    fun setConfig(
        c: Context, id: Int, queue: String?, bg: String, opacity: Int,
        ringsSetting: String = AS_APP, labelsSetting: String = AS_APP,
    ) {
        prefs(c).edit {
            putString("q_$id", queue).putString("bg_$id", bg).putInt("a_$id", opacity.coerceIn(0, 100))
                .putString("r_$id", ringsSetting).putString("l_$id", labelsSetting)
        }
    }

    /** Widgets that were removed from the home screen: their settings are not needed any more. */
    fun forget(c: Context, ids: IntArray) {
        prefs(c).edit { for (id in ids) remove("q_$id").remove("bg_$id").remove("a_$id").remove("r_$id").remove("l_$id") }
    }

    private val providers = listOf(
        SmallWidget::class.java, MediumWidget::class.java, LargeWidget::class.java,
        TodayWidget::class.java, BarsWidget::class.java, EventsWidget::class.java,
        RibbonStripWidget::class.java, HorizonWidget::class.java, RadarWidget::class.java,
        CountdownWidget::class.java, NextWidget::class.java, PeriodWidget::class.java, ChangeTimeWidget::class.java,
    )

    /** Redraws every widget of the app; plans the next minute tick while there is one, cancels it otherwise. */
    fun updateAll(c: Context) {
        val app = c.applicationContext
        val mgr = AppWidgetManager.getInstance(app)
        var any = false
        for (p in providers) {
            val ids = mgr.getAppWidgetIds(ComponentName(app, p))
            if (ids.isEmpty()) continue
            any = true
            update(app, mgr, p, ids)
        }
        if (any) scheduleTick(app) else cancelTick(app)
    }

    fun update(c: Context, mgr: AppWidgetManager, provider: Class<*>, ids: IntArray) {
        val now = ZonedDateTime.now(Schedule.ZONE)
        val snaps = HashMap<String?, Snapshot>() // widgets of the same queue share one reading of the data
        for (id in ids) {
            val snap = snaps.getOrPut(queueOf(c, id)) { Snapshot(c, now, queueOf(c, id)) }
            val o = mgr.getAppWidgetOptions(id)
            val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            val ring = ringConfig(c, id)
            val views = views(c, provider, snap, w, h, ring)
            // the background is a layer of its own, so that its opacity can change without the text fading
            views.setImageViewResource(R.id.bg, background(bgOf(c, id), snap))
            views.setInt(R.id.bg, "setImageAlpha", opacityOf(c, id) * 255 / 100)
            views.setOnClickPendingIntent(R.id.root, open(c))
            mgr.updateAppWidget(id, views)
        }
    }

    private fun views(c: Context, provider: Class<*>, snap: Snapshot, w: Int, h: Int, ring: RingConfig): RemoteViews = when (provider) {
        SmallWidget::class.java -> small(c, snap, w, h)
        MediumWidget::class.java -> medium(c, snap, w, ring)
        TodayWidget::class.java -> today(c, snap, ring)
        BarsWidget::class.java -> bars(c, snap, w, h)
        RibbonStripWidget::class.java -> ribbonStrip(c, snap, w, h)
        HorizonWidget::class.java -> horizon(c, snap, w, h)
        RadarWidget::class.java -> radar(c, snap, w, h)
        EventsWidget::class.java -> events(c, snap, h, ring)
        CountdownWidget::class.java -> unitCountdown(c, snap)
        NextWidget::class.java -> unitNext(c, snap)
        PeriodWidget::class.java -> unitPeriod(c, snap, w, h)
        ChangeTimeWidget::class.java -> unitChange(c, snap)
        else -> large(c, snap, h, ring)
    }

    /** A widget as it would be drawn at [widthDp] x [heightDp] now, for the preview screen of the debug build. */
    internal fun preview(c: Context, provider: Class<*>, widthDp: Int, heightDp: Int, now: ZonedDateTime = ZonedDateTime.now(Schedule.ZONE)): RemoteViews {
        val snap = Snapshot(c, now, null)
        val v = views(c, provider, snap, widthDp, heightDp, ringConfig(c, -1))
        v.setImageViewResource(R.id.bg, background(BG_DARK, snap))
        return v
    }

    // ---------------------------------------------------------------- what the widgets say

    /** The state of the main queue at one moment and the words for it. */
    private class Snapshot(val c: Context, val now: ZonedDateTime, val q: String?) {
        val days = Store.load(c, Settings.maybeIsOff(c), q)
        val maybe = Store.loadMaybe(c, q)
        val st = Schedule.status(days, now)
        val switching = st != null && Schedule.at(maybe, now) == true
        val today = now.toLocalDate()
        private val midnight = today.plusDays(1).atStartOfDay(Schedule.ZONE)

        val color = when { st == null -> Palette.LABEL; switching -> Palette.AMBER; st.off -> Palette.RED; else -> Palette.GREEN }

        private val yellow = Settings.maybeIsOff(c)
        val periods = Ribbon.periods(days[today], maybe[today], yellow)
        val totals = Ribbon.totals(periods, Schedule.slotOf(now))
        private val tomorrowDate = today.plusDays(1)
        /** Minutes without power tomorrow, or null while there is no schedule for it. */
        val tomorrowOff: Int? = days[tomorrowDate]?.let { f -> Ribbon.periods(f, maybe[tomorrowDate], yellow).filter { it.off }.sumOf { it.minutes } }

        /** The day said in words, for the screen reader that cannot see the pictures. */
        val description: String = RibbonText.describe(c, days, maybe, Settings.maybeIsOff(c), now)

        /** The ribbon of this reading as a bitmap [widthDp] wide. */
        fun ribbon(widthDp: Float, style: RibbonStyle, before: Int = Ribbon.WATCH_BEFORE, count: Int = Ribbon.SLOTS): android.graphics.Bitmap =
            RibbonBitmap.render(c, Ribbon.sliding(days, maybe, yellow, now, before, count), widthDp, style)

        val stateWord: String = c.getString(
            when { st == null -> CoreR.string.no_data; switching -> R.string.widget_state_switching; st.off -> R.string.widget_state_off; else -> R.string.widget_state_on }
        )

        val queue: String = c.getString(CoreR.string.queue_upper, q?.let { Extra.queue(it) } ?: Settings.queue(c)) +
            (q?.let { Extra.region(it) }?.takeIf { it != Settings.region(c) }?.let { " · " + Extra.shortRegion(c, it).uppercase() } ?: "") +
            Settings.labelOf(c, q).takeIf { it.isNotEmpty() }.let { if (it == null) "" else " · " + it.uppercase() }

        /** "1h 23m", rounded up like everywhere else; "≥ 1h 23m" when the data ends before the change. */
        val countdown: String = st?.let {
            val left = Fmt.duration(c, it.remaining(now).plusSeconds(59))
            if (it.changeIsMinimum) c.getString(CoreR.string.at_least, left) else left
        }.orEmpty()

        /** The current phase within today: "20:00–24:00". */
        val range: String = st?.let {
            val from = if (it.since.isAfter(today.atStartOfDay(Schedule.ZONE))) it.since else today.atStartOfDay(Schedule.ZONE)
            val to = if (it.changeAt.isBefore(midnight)) it.changeAt else midnight
            c.getString(CoreR.string.time_range, clock(from, now), clock(to, now))
        }.orEmpty()

        /** The clock time of the next change, "23:30" (empty when the data ends before it). */
        val until: String = st?.takeIf { !it.changeIsMinimum }?.let { clock(it.changeAt, now) }.orEmpty()

        /** The time of the next change: "power returns at 23:30". */
        val change: String = st?.let {
            if (it.changeIsMinimum) c.getString(CoreR.string.until_no_change)
            else c.getString(if (it.off) CoreR.string.power_on_at else CoreR.string.power_off_at, clock(it.changeAt, now))
        }.orEmpty()

        /** How long the phase after it lasts ("then 3h with power"); empty when the "next phase" line is switched off. */
        val thenLine: String = st?.let { s ->
            s.nextLen?.takeIf { Settings.tileShowNext(c) }?.let { len ->
                val l = (if (s.nextEndIsMinimum) "≥ " else "") + Fmt.duration(c, len)
                c.getString(if (s.off) CoreR.string.next_with_power else CoreR.string.next_without_power, l)
            }
        }.orEmpty()

        /** The short form for a small widget: "then 2h 30m" (the colour says whether that phase is an outage). */
        val thenShort: String = st?.let { s ->
            s.nextLen?.takeIf { Settings.tileShowNext(c) }?.let { len ->
                c.getString(R.string.widget_radar_then, (if (s.nextEndIsMinimum) "≥ " else "") + Fmt.duration(c, len))
            }
        }.orEmpty()

        /** The phase that follows is without power: the current one has power. */
        val thenIsOff: Boolean = st?.off == false

        /** Nothing more changes today: the next change is after midnight, or it is not known (the same case as the last line of [next]). */
        val noMoreToday: Boolean = st != null && (st.changeIsMinimum || st.changeAt.isAfter(midnight))

        /** What comes next today, or that nothing more changes today. */
        val next: String = st?.let {
            val changesToday = !it.changeIsMinimum && it.changeAt.isBefore(midnight)
            when {
                changesToday -> {
                    val end = it.nextEnd?.let { e -> if (e.isBefore(midnight)) e else midnight }
                    val span = if (end == null) clock(it.changeAt, now)
                    else c.getString(CoreR.string.time_range, clock(it.changeAt, now), clock(end, now))
                    c.getString(if (it.off) R.string.widget_then_on else R.string.widget_then_off, span)
                }
                // the state really changes at midnight (tomorrow's schedule is known)
                !it.changeIsMinimum && it.changeAt == midnight ->
                    c.getString(if (it.off) CoreR.string.power_on_at else CoreR.string.power_off_at, "24:00")
                else -> c.getString(R.string.widget_no_more_changes)
            }
        }.orEmpty()

        fun ring(
            date: java.time.LocalDate, isToday: Boolean, rings: Int, labels: RingLabels,
            withCenter: Boolean = false, withDayName: Boolean = true,
        ): android.graphics.Bitmap =
            WidgetRing.render(
                days[date], maybe[date], if (isToday) Schedule.slotOf(now) else -1,
                if (isToday) now.hour * 60 + now.minute else -1, rings, Settings.maybeIsOff(c), labels,
                center = if (withCenter) center(date, isToday, withDayName) else null
            )

        /** The words in the middle of a day's ring, the same as on the app's dial: "19 November", "Today", "−15h". */
        private fun center(date: java.time.LocalDate, isToday: Boolean, withDayName: Boolean): RingCenter {
            val flags = days[date]
            val (summary, color) = when {
                flags == null -> c.getString(CoreR.string.no_schedule_yet) to Palette.LABEL
                flags.none { it } -> c.getString(CoreR.string.power_all_day) to Palette.GREEN
                else -> c.getString(CoreR.string.minus, Fmt.duration(c, Schedule.offDuration(flags))) to Palette.RED
            }
            return RingCenter(
                date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.getDefault())),
                if (!withDayName) "" else c.getString(if (isToday) CoreR.string.today else CoreR.string.tomorrow), summary, color
            )
        }
    }

    /** The background of a widget: dark, tinted by the state, or none at all. */
    private fun background(bg: String, s: Snapshot): Int = when (bg) {
        BG_CLEAR -> R.drawable.widget_bg_clear
        BG_STATE -> when (s.color) {
            Palette.GREEN -> R.drawable.widget_bg_green
            Palette.RED -> R.drawable.widget_bg_red
            Palette.AMBER -> R.drawable.widget_bg_amber
            else -> R.drawable.widget_bg
        }
        else -> R.drawable.widget_bg
    }

    // ---------------------------------------------------------------- the three layouts

    private fun small(c: Context, s: Snapshot, widthDp: Int, heightDp: Int): RemoteViews {
        // one launcher row is about 105 dp high on a phone, two rows about 235 dp
        val tall = heightDp >= 160
        val v = RemoteViews(c.packageName, if (tall) R.layout.widget_small_tall else R.layout.widget_small)
        v.setInt(R.id.dot, "setColorFilter", s.color)
        v.setTextViewText(R.id.state, s.stateWord)
        v.setTextViewText(R.id.range, s.range)
        // two cells are about 160 dp wide: "Then no power 21:30 – 24:00" does not fit and was cut off, so the narrow widget says
        // how long the next phase lasts ("then 2h 30m") in the colour of that phase; the time of the change is in the range above
        val narrow = widthDp < 200
        if (narrow && s.noMoreToday) {
            // the long line says "No more changes today"; "then 1h" would be the phase after tomorrow's change, with no day, and contradict it
            v.setTextViewText(R.id.line2, c.getString(R.string.widget_no_more_changes_short))
            v.setTextColor(R.id.line2, Palette.LABEL)
            v.setTextViewTextSize(R.id.line2, android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
        } else if (narrow && s.thenShort.isNotEmpty()) {
            v.setTextViewText(R.id.line2, cap(s.thenShort))
            v.setTextColor(R.id.line2, if (s.thenIsOff) Palette.RED else Palette.GREEN)
        } else {
            v.setTextViewText(R.id.line2, s.next)
            v.setTextColor(R.id.line2, Palette.LABEL)
        }
        v.setTextViewText(R.id.countdown, s.countdown)
        // a wide compact widget has room for the countdown on the right
        if (!tall) v.setViewVisibility(R.id.countdown, if (widthDp >= 200 && s.st != null) android.view.View.VISIBLE else android.view.View.GONE)
        // the ribbon of the next hours under the text, if there is room for it
        val room = heightDp >= 90
        if (room) v.setImageViewBitmap(R.id.ribbon, s.ribbon((widthDp - 28).coerceAtLeast(90).toFloat(), RibbonStyle(barDp = 12f, chips = false, ticks = false), before = 8, count = 20))
        if (room) v.setContentDescription(R.id.ribbon, s.description)
        v.setViewVisibility(R.id.ribbon, if (room) android.view.View.VISIBLE else android.view.View.GONE)
        return v
    }

    private fun medium(c: Context, s: Snapshot, widthDp: Int, ring: RingConfig): RemoteViews {
        val wide = widthDp >= 250
        val v = RemoteViews(c.packageName, if (wide) R.layout.widget_medium else R.layout.widget_medium_sq)
        // a 2x2 ring is too small for all the numbers: it keeps only the current hour
        val labels = if (!wide && (ring.labels == RingLabels.BOTH || ring.labels == RingLabels.OUTER)) RingLabels.CURRENT else ring.labels
        // the date and the total in the middle of the wide one; the text beside it already says what is happening
        v.setImageViewBitmap(R.id.ring, s.ring(s.today, true, ring.rings, labels, withCenter = wide, withDayName = false))
        v.setTextViewText(R.id.state, s.stateWord)
        v.setTextColor(R.id.state, s.color)
        v.setTextViewText(R.id.countdown, s.countdown)
        if (wide) {
            v.setTextViewText(R.id.queue, s.queue)
            v.setTextViewText(R.id.range, s.range)
            v.setTextViewText(R.id.line2, s.next)
        }
        return v
    }

    private fun large(c: Context, s: Snapshot, heightDp: Int, ring: RingConfig): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_large)
        v.setTextViewText(R.id.queue, s.queue)
        v.setTextViewText(R.id.state, s.stateWord)
        v.setTextColor(R.id.state, s.color)
        v.setTextViewText(R.id.countdown, s.countdown)
        val tomorrow = s.today.plusDays(1)
        // the ring takes the height the lists leave (it is scaled to fit), so it only needs a little room; a 4x4 widget
        // on a launcher with low cells is about 330 dp high, a two-row one about 235 dp and shows the lists only
        val rings = heightDp >= 260
        for ((ringView, date, isToday) in listOf(Triple(R.id.ringToday, s.today, true), Triple(R.id.ringTomorrow, tomorrow, false))) {
            if (rings) v.setImageViewBitmap(ringView, s.ring(date, isToday, ring.rings, ring.labels, withCenter = true, withDayName = false))
            v.setViewVisibility(ringView, if (rings) android.view.View.VISIBLE else android.view.View.GONE)
        }
        day(c, v, s, s.today, true, R.id.titleToday, R.id.listToday)
        day(c, v, s, tomorrow, false, R.id.titleTomorrow, R.id.listTomorrow)
        // with the rings the date and the total are in the middle of them (the date says which day it is); without
        // the rings the title says it all
        for (t in listOf(R.id.titleToday, R.id.titleTomorrow)) v.setViewVisibility(t, if (rings) android.view.View.GONE else android.view.View.VISIBLE)
        return v
    }

    // ---------------------------------------------------------------- the newer 4x4 layouts

    private fun header(v: RemoteViews, s: Snapshot) {
        v.setTextViewText(R.id.queue, s.queue)
        v.setTextViewText(R.id.state, s.stateWord)
        v.setTextColor(R.id.state, s.color)
        v.setTextViewText(R.id.countdown, s.countdown)
    }

    /** The name of a day, then what the day adds up to in a colour of its own (the title itself is white). */
    private fun withSummary(name: String, sep: String, summary: String, color: Int): CharSequence =
        android.text.SpannableString(name + sep + summary).apply {
            setSpan(
                android.text.style.ForegroundColorSpan(color), name.length + sep.length, length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }

    /** "Tomorrow  −8h" (the total in red), "Tomorrow · no schedule yet" (grey), "Today · power all day" (green). */
    private fun dayTitle(c: Context, s: Snapshot, date: java.time.LocalDate, isToday: Boolean): CharSequence {
        val flags = s.days[date]
        val name = c.getString(if (isToday) CoreR.string.today else CoreR.string.tomorrow)
        return when {
            flags == null -> withSummary(name, "  ·  ", c.getString(CoreR.string.no_schedule_yet), Palette.LABEL)
            flags.none { it } -> withSummary(name, "  ·  ", c.getString(CoreR.string.power_all_day), Palette.GREEN)
            else -> withSummary(name, "  ", c.getString(CoreR.string.minus, Fmt.duration(c, Schedule.offDuration(flags))), Palette.RED)
        }
    }

    private fun bar(s: Snapshot, date: java.time.LocalDate, isToday: Boolean, ticks: Boolean) = WidgetBar.render(
        s.days[date], s.maybe[date], if (isToday) Schedule.slotOf(s.now) else -1,
        if (isToday) s.now.hour * 60 + s.now.minute else -1, Settings.maybeIsOff(s.c), ticks
    )

    /** At most [max] outages of a day; when there are more, the ones that are over go first, then "+N". */
    private fun outageRows(c: Context, v: RemoteViews, s: Snapshot, date: java.time.LocalDate, isToday: Boolean, list: Int, max: Int) {
        v.removeAllViews(list)
        val flags = s.days[date]
        if (flags == null) {
            v.addView(list, row(c, Palette.LABEL, c.getString(CoreR.string.no_schedule_yet), "", false))
            return
        }
        val cur = if (isToday) Schedule.slotOf(s.now) else -1
        var ranges = Schedule.offRanges(flags)
        if (ranges.isEmpty()) v.addView(list, row(c, Palette.GREEN, c.getString(CoreR.string.power_all_day), "", false))
        if (ranges.size > max) ranges = ranges.drop(minOf(ranges.count { cur >= 0 && it.second <= cur }, ranges.size - max))
        val extra = ranges.size - max
        for ((a, b) in ranges.take(max)) {
            val past = cur >= 0 && b <= cur
            val active = cur in a until b
            v.addView(list, row(
                c, if (past) Palette.RED_DIM else Palette.RED,
                c.getString(CoreR.string.time_range, Schedule.slotTime(a), Schedule.slotTime(b)) + if (active) " \u25B6" else "",
                Fmt.duration(c, Duration.ofMinutes((b - a) * 30L)),
                active, past
            ))
        }
        if (extra > 0) v.addView(list, row(c, Palette.LABEL, "+$extra", "", false))
    }

    /** The next changes of the state, across midnight: "16:00  Power goes off  in 1h 20m". */
    private fun upcoming(c: Context, v: RemoteViews, s: Snapshot, list: Int, max: Int) {
        v.removeAllViews(list)
        val changes = Schedule.changes(s.days, s.now, max)
        if (changes.isEmpty()) {
            v.addView(list, row(c, Palette.LABEL, c.getString(if (s.st == null) CoreR.string.no_schedule_yet else R.string.widget_no_more_changes), "", false))
            return
        }
        for ((i, t) in changes.withIndex()) {
            val off = Schedule.at(s.days, t) == true
            val r = RemoteViews(c.packageName, R.layout.widget_event_row)
            r.setInt(R.id.dot, "setColorFilter", if (off) Palette.RED else Palette.GREEN)
            val time = "%02d:%02d".format(t.hour, t.minute)
            r.setTextViewText(R.id.time, if (t.toLocalDate() == s.today) time else c.getString(R.string.widget_tomorrow_short) + " " + time)
            r.setTextColor(R.id.time, if (i == 0) Palette.WHITE else Palette.GREY)
            r.setTextViewText(R.id.what, c.getString(if (off) R.string.widget_event_off else R.string.widget_event_on))
            r.setTextViewText(R.id.left, c.getString(R.string.widget_in, Fmt.duration(c, Duration.between(s.now, t).plusSeconds(59))))
            v.addView(list, r)
        }
    }

    private fun today(c: Context, s: Snapshot, ring: RingConfig): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_today)
        header(v, s)
        val tomorrow = s.today.plusDays(1)
        v.setImageViewBitmap(R.id.ringToday, s.ring(s.today, true, ring.rings, ring.labels, withCenter = true, withDayName = false))
        outageRows(c, v, s, s.today, true, R.id.listToday, 3)
        v.setTextViewText(R.id.titleTomorrow, dayTitle(c, s, tomorrow, false))
        // no bar for a day that is not known: the strip is then one line
        val known = s.days[tomorrow] != null
        if (known) v.setImageViewBitmap(R.id.barTomorrow, bar(s, tomorrow, false, ticks = false))
        v.setViewVisibility(R.id.barTomorrow, if (known) android.view.View.VISIBLE else android.view.View.GONE)
        return v
    }

    /** 4x2: the state, the countdown and what comes next, the ribbon and three totals; the next changes if it is taller. */
    private fun bars(c: Context, s: Snapshot, widthDp: Int, heightDp: Int): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_bars)
        v.setTextViewText(R.id.state, s.stateWord)
        v.setTextColor(R.id.state, s.color)
        v.setTextViewText(R.id.queue, s.queue)
        v.setTextViewText(R.id.countdown, s.countdown)
        v.setTextViewText(R.id.line1, s.change)
        v.setTextViewText(R.id.line2, s.thenLine)
        // what fits: the totals need about 190 dp, the names of the days about 150 dp
        val full = heightDp >= 190
        v.setImageViewBitmap(R.id.ribbon, s.ribbon((widthDp - 28).coerceAtLeast(160).toFloat(), RibbonStyle(barDp = if (full) 30f else 22f, chips = heightDp >= 150)))
        v.setContentDescription(R.id.ribbon, s.description)
        v.setViewVisibility(R.id.stats, if (full) android.view.View.VISIBLE else android.view.View.GONE)
        if (full) stats(c, v, s)
        val rows = ((heightDp - 215) / 22).coerceIn(0, 5)
        if (rows > 0) upcoming(c, v, s, R.id.listEvents, rows) else v.removeAllViews(R.id.listEvents)
        v.setViewVisibility(R.id.listEvents, if (rows > 0) android.view.View.VISIBLE else android.view.View.GONE)
        return v
    }

    /** Three totals: so far, still to come, tomorrow. Time without power is always red; none is a dash. */
    private fun stats(c: Context, v: RemoteViews, s: Snapshot) {
        fun minus(min: Int) = c.getString(CoreR.string.minus, Fmt.duration(c, Duration.ofMinutes(min.toLong())))
        v.setTextViewText(R.id.statWasLabel, c.getString(R.string.widget_stat_was))
        v.setTextViewText(R.id.statLeftLabel, c.getString(R.string.widget_stat_left))
        v.setTextViewText(R.id.statTomorrowLabel, c.getString(R.string.widget_stat_tomorrow))
        v.setTextViewText(R.id.statWas, if (s.totals.past > 0) minus(s.totals.past) else "—")
        v.setTextColor(R.id.statWas, if (s.totals.past > 0) Palette.RED_MUTED else Palette.LABEL)
        v.setTextViewText(R.id.statLeft, if (s.totals.left > 0) minus(s.totals.left) else "—")
        v.setTextColor(R.id.statLeft, if (s.totals.left > 0) Palette.RED else Palette.LABEL)
        val t = s.tomorrowOff
        v.setTextViewText(R.id.statTomorrow, when { t == null -> c.getString(CoreR.string.ribbon_expected); t > 0 -> minus(t); else -> c.getString(CoreR.string.power_all_day) })
        v.setTextColor(R.id.statTomorrow, when { t == null -> Palette.LABEL; t > 0 -> Palette.RED; else -> Palette.GREEN })
    }

    /** 2x2: the ring that turns, with the state, the countdown, the time of the change and the next phase in the middle. */
    private fun radar(c: Context, s: Snapshot, widthDp: Int, heightDp: Int): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_radar)
        v.setImageViewBitmap(R.id.radar, RadarBitmap.render(c, Ribbon.watch(s.days, s.maybe, Settings.maybeIsOff(c), s.now), minOf(widthDp, heightDp).toFloat()))
        v.setContentDescription(R.id.radar, s.description)
        v.setTextViewText(R.id.state, s.stateWord)
        v.setTextColor(R.id.state, s.color)
        v.setTextViewText(R.id.countdown, s.countdown)
        v.setTextViewText(R.id.line1, if (s.until.isEmpty()) "" else c.getString(CoreR.string.until_time, s.until))
        v.setTextViewText(R.id.line2, s.thenShort)
        v.setTextColor(R.id.line2, if (s.thenIsOff) Palette.RED else Palette.GREEN)
        return v
    }

    /** A cell lower than this (dp) gets the tight strip: no day names, a thick ribbon with the hours under it. */
    private const val STRIP_LOW_DP = 100

    /**
     * 4x1: the state with the time of the change, the countdown in the colour of the state, and the ribbon. The ribbon
     * is drawn for the real height of the widget: a bitmap taller than the cell would be shrunk by the ImageView
     * (launchers like HyperOS give a 1-cell widget about 75 dp), leaving a small ribbon with tiny labels.
     */
    private fun ribbonStrip(c: Context, s: Snapshot, widthDp: Int, heightDp: Int): RemoteViews {
        val low = heightDp in 1 until STRIP_LOW_DP // 0: the launcher has not told the size yet
        val v = RemoteViews(c.packageName, if (low) R.layout.widget_ribbon_strip_low else R.layout.widget_ribbon_strip)
        v.setInt(R.id.dot, "setColorFilter", s.color)
        v.setTextViewText(R.id.state, if (s.st == null || s.until.isEmpty()) s.stateWord else s.stateWord + " · " + s.until)
        v.setTextViewText(R.id.countdown, s.countdown)
        v.setTextColor(R.id.countdown, s.color)
        // what the paddings and the text line of the layout take, dp
        val chrome = if (low) 30 else 38
        val avail = ((if (heightDp > 0) heightDp else 105) - chrome).coerceAtLeast(24)
        v.setImageViewBitmap(R.id.ribbon, s.ribbon((widthDp - 28).coerceAtLeast(160).toFloat(), stripStyle(c, avail.toFloat(), low)))
        v.setContentDescription(R.id.ribbon, s.description)
        return v
    }

    /** The thickest ribbon that fits into [availDp]; a low cell gets the hours but not the day names. */
    private fun stripStyle(c: Context, availDp: Float, low: Boolean): RibbonStyle {
        val painter = RibbonPainter(c)
        val d = c.resources.displayMetrics.density
        var bar = if (low) 28f else 26f
        while (bar > 8f) {
            val st = RibbonStyle(barDp = bar, labelSp = if (low) 10f else 11f, chips = !low, ticks = true)
            if (painter.height(st) / d <= availDp) return st
            bar -= 1f
        }
        return RibbonStyle(barDp = 8f, chips = false, ticks = false)
    }


    // ---------------------------------------------------------------- 1x1

    /** What comes after the current phase has the opposite colour: green after an outage, red after power. */
    private fun nextColor(s: Snapshot) = if (s.st?.off == true) Palette.GREEN else Palette.RED

    /** The time of the next change, or "—:—" while the data ends before it. */
    private fun nextTime(s: Snapshot) = s.until.ifEmpty { if (s.st == null) "" else "—:—" }

    /** Every line of the 1x1 widgets starts with a capital letter, like the state word does. */
    private fun cap(t: String) = t.replaceFirstChar { it.uppercase() }

    /**
     * A one-cell widget is about 61 dp wide on HyperOS (the text gets 45 dp) and the font may be larger than the default: "No power"
     * is "Немає", not "Світла немає". "No data" keeps its words.
     */
    private fun unitState(c: Context, s: Snapshot): String {
        val st = s.st ?: return c.getString(R.string.widget_unit_state_nodata)
        return c.getString(when { s.switching -> R.string.widget_unit_state_maybe; st.off -> R.string.widget_unit_state_off; else -> R.string.widget_unit_state_on })
    }

    /** "1h 30m" in two lines ("1h" over "30m") when it is too long for the width of a one-cell widget; short ones stay as they are. */
    private fun stack(t: String): String {
        if (t.length <= 6 || ' ' !in t) return t
        // "≥ 5h 35m" (the data ends before the change) is split as "≥ 5h" over "35m", not "≥" over "5h 35m"
        val first = if (t.startsWith("≥ ") && t.count { it == ' ' } >= 2) t.indexOf(' ', 2) else t.indexOf(' ')
        return t.substring(0, first) + "\n" + t.substring(first + 1)
    }

    /** "power for", "no power for", "switching for": what the time left refers to. */
    private fun leftWord(c: Context, s: Snapshot): String {
        val st = s.st ?: return s.stateWord
        return c.getString(
            when { s.switching -> R.string.widget_unit_left_switching; st.off -> R.string.widget_unit_left_off; else -> R.string.widget_unit_left_on }
        )
    }

    /** Dark text for the half of the card that is filled with the colour of the state. */
    private fun onState(s: Snapshot): Int = when (s.color) {
        Palette.GREEN -> 0xFF0B3D1F.toInt()
        Palette.RED -> 0xFF4A1215.toInt()
        Palette.AMBER -> 0xFF4A3000.toInt()
        else -> 0xFF14161A.toInt()
    }

    /** A: the state, the time left in the colour of the state, "until 02:00". */
    private fun unitCountdown(c: Context, s: Snapshot): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_unit_countdown)
        v.setTextViewText(R.id.state, unitState(c, s))
        v.setTextViewText(R.id.countdown, if (s.st == null) "—" else stack(s.countdown))
        v.setTextColor(R.id.countdown, s.color)
        v.setTextViewText(R.id.until, if (s.until.isEmpty()) "" else cap(c.getString(CoreR.string.until_time, s.until)))
        v.setContentDescription(R.id.root, s.description)
        return v
    }

    /** C2: the top half says how long this lasts, the bottom half what comes next and when. */
    private fun unitNext(c: Context, s: Snapshot): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_unit_next)
        v.setInt(R.id.top, "setColorFilter", s.color)
        val on = onState(s)
        v.setTextViewText(R.id.topLabel, cap(leftWord(c, s)))
        v.setTextColor(R.id.topLabel, on)
        v.setTextViewText(R.id.topValue, s.countdown)
        v.setTextColor(R.id.topValue, on)
        v.setTextViewText(R.id.nextLabel, if (s.st == null) "" else cap(c.getString(if (s.st.off) R.string.widget_unit_next_on else R.string.widget_unit_next_off)))
        v.setTextColor(R.id.nextLabel, nextColor(s))
        v.setTextViewText(R.id.nextTime, nextTime(s))
        v.setContentDescription(R.id.root, s.description)
        return v
    }

    /** D: the ring is the share of the current phase that is left; the time left in the middle. */
    private fun unitPeriod(c: Context, s: Snapshot, widthDp: Int, heightDp: Int): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_unit_period)
        val total = s.st?.let { Duration.between(it.since, it.changeAt) }
        val left = s.st?.remaining(s.now)
        // the data may end before the change: the length of the phase is then unknown, the ring is full
        val fraction = if (s.st == null || s.st.changeIsMinimum || total == null || left == null || total.isZero) 1f
        else (left.toMillis().toFloat() / total.toMillis()).coerceIn(0f, 1f)
        val size = minOf(widthDp, heightDp).coerceIn(40, 200)
        v.setImageViewBitmap(R.id.ring, PeriodRingBitmap.render(c, fraction, s.color, size.toFloat()))
        v.setTextViewText(R.id.countdown, if (s.st == null) "—" else stack(s.countdown))
        v.setTextColor(R.id.countdown, s.color)
        v.setInt(R.id.nextDot, "setColorFilter", nextColor(s))
        v.setViewVisibility(R.id.nextDot, if (s.st == null) android.view.View.GONE else android.view.View.VISIBLE)
        v.setTextViewText(R.id.nextTime, nextTime(s))
        v.setContentDescription(R.id.root, s.description)
        return v
    }

    /** E: "power off at 02:00" in big digits, the state above it and the time left below. */
    private fun unitChange(c: Context, s: Snapshot): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_unit_change)
        v.setTextViewText(R.id.state, unitState(c, s))
        v.setTextColor(R.id.state, s.color)
        v.setTextViewText(R.id.atLabel, if (s.st == null) "" else cap(c.getString(if (s.st.off) R.string.widget_unit_at_on else R.string.widget_unit_at_off)))
        v.setTextColor(R.id.atLabel, nextColor(s))
        v.setTextViewText(R.id.time, nextTime(s))
        // just the time left: "In 1h 30m" does not fit a one-cell widget, the line above already says what happens at that time
        v.setTextViewText(R.id.left, if (s.st == null) "" else s.countdown)
        v.setContentDescription(R.id.root, s.description)
        return v
    }

    /** One line of a list: a dot, the time (with an optional tag after it) and what is said on the right. */
    private fun listRow(c: Context, dot: Int, time: String, tag: String?, right: String, timeColor: Int, rightColor: Int, tagColor: Int = Palette.TOMORROW_LIGHT): RemoteViews {
        val r = RemoteViews(c.packageName, R.layout.widget_event_row)
        r.setInt(R.id.dot, "setColorFilter", dot)
        r.setTextViewText(R.id.time, time)
        r.setTextColor(R.id.time, timeColor)
        r.setTextViewText(R.id.what, tag.orEmpty())
        r.setTextColor(R.id.what, tagColor)
        r.setTextViewText(R.id.left, right)
        r.setTextColor(R.id.left, rightColor)
        return r
    }

    /** 4x4: the ribbon, the periods of today (the over ones dark, a tick) and the next changes (tomorrow's tagged). */
    private fun horizon(c: Context, s: Snapshot, widthDp: Int, heightDp: Int): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_horizon)
        header(v, s)
        v.setImageViewBitmap(R.id.ribbon, s.ribbon((widthDp - 28).coerceAtLeast(160).toFloat(), RibbonStyle(barDp = 26f)))
        v.setContentDescription(R.id.ribbon, s.description)
        val rows = ((heightDp - 150) / 24).coerceIn(3, 9)
        val cur = Schedule.slotOf(s.now)
        val dim = 0xFF4F565F.toInt()
        // of many periods the over ones go first
        val firstLive = s.periods.indexOfFirst { it.to > cur }.coerceAtLeast(0)
        val shown = s.periods.drop(minOf(firstLive, (s.periods.size - rows).coerceAtLeast(0))).take(rows)
        val head = if (s.totals.all > 0) withSummary(c.getString(CoreR.string.today).uppercase(), " · ", c.getString(CoreR.string.minus, Fmt.duration(c, Duration.ofMinutes(s.totals.all.toLong()))), Palette.RED)
        else c.getString(CoreR.string.today).uppercase()
        v.setTextViewText(R.id.titleToday, head)
        v.setTextViewText(R.id.titleNext, c.getString(CoreR.string.ribbon_next).uppercase())
        v.removeAllViews(R.id.listPeriods)
        if (shown.isEmpty()) v.addView(R.id.listPeriods, listRow(c, Palette.LABEL, c.getString(CoreR.string.no_schedule_yet), null, "", Palette.GREY, Palette.LABEL))
        for (p in shown) {
            val past = p.to <= cur
            val active = cur >= p.from && cur < p.to
            val col = if (p.off) Palette.RED else Palette.GREEN
            val dot = if (past) (if (p.off) 0xFF3B1A1C.toInt() else 0xFF16301F.toInt()) else col
            val right = if (active) Fmt.duration(c, Duration.ofMinutes(p.minutes.toLong())) else if (past) "✓" else Fmt.duration(c, Duration.ofMinutes(p.minutes.toLong()))
            v.addView(R.id.listPeriods, listRow(c, dot, Ribbon.clock(p.from) + "–" + Ribbon.clock(p.to), if (active) "\u25B6" else null, right,
                if (past) dim else if (active) Palette.WHITE else Palette.GREY, if (past) dim else col,
                tagColor = col))
        }
        v.removeAllViews(R.id.listNext)
        val changes = Schedule.changes(s.days, s.now, rows)
        if (changes.isEmpty()) v.addView(R.id.listNext, listRow(c, Palette.LABEL, c.getString(if (s.st == null) CoreR.string.no_schedule_yet else R.string.widget_no_more_changes), null, "", Palette.GREY, Palette.LABEL))
        // tomorrow's changes have their time in the tomorrow blue (a word would not fit the narrow column)
        for ((i, t) in changes.withIndex()) {
            val off = Schedule.at(s.days, t) == true
            val tomorrow = t.toLocalDate() != s.today
            v.addView(R.id.listNext, listRow(c, if (off) Palette.RED else Palette.GREEN, "%02d:%02d".format(t.hour, t.minute),
                null,
                c.getString(R.string.widget_in, Fmt.duration(c, Duration.between(s.now, t).plusSeconds(59))),
                if (tomorrow) Palette.TOMORROW_LIGHT else if (i == 0) Palette.WHITE else Palette.GREY, Palette.LABEL))
        }
        return v
    }

    private fun events(c: Context, s: Snapshot, heightDp: Int, ring: RingConfig): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_events)
        header(v, s)
        val rings = heightDp >= 230
        if (rings) v.setImageViewBitmap(R.id.ringToday, s.ring(s.today, true, ring.rings, ring.labels, withCenter = true, withDayName = false))
        v.setViewVisibility(R.id.ringToday, if (rings) android.view.View.VISIBLE else android.view.View.GONE)
        upcoming(c, v, s, R.id.listEvents, ((heightDp - 90 - if (rings) 130 else 0) / 22).coerceIn(2, 6))
        return v
    }

    /** The title of a day and the list of its outages. */
    private fun day(c: Context, v: RemoteViews, s: Snapshot, date: java.time.LocalDate, isToday: Boolean, title: Int, list: Int) {
        val flags = s.days[date]
        val cur = if (isToday) Schedule.slotOf(s.now) else -1
        val name = c.getString(if (isToday) CoreR.string.today else CoreR.string.tomorrow)
        v.setTextViewText(
            title,
            if (flags == null || flags.none { it }) name
            else withSummary(name, "  ", c.getString(CoreR.string.minus, Fmt.duration(c, Schedule.offDuration(flags))), Palette.RED)
        )
        v.removeAllViews(list)
        if (flags == null) {
            v.addView(list, row(c, Palette.LABEL, c.getString(CoreR.string.no_schedule_yet), "", false))
            return
        }
        val ranges = Schedule.offRanges(flags)
        if (ranges.isEmpty()) v.addView(list, row(c, Palette.GREEN, c.getString(CoreR.string.power_all_day), "", false))
        for ((a, b) in ranges) {
            val past = cur >= 0 && b <= cur
            val active = cur in a until b
            v.addView(list, row(
                c, if (past) Palette.RED_DIM else Palette.RED,
                c.getString(CoreR.string.time_range, Schedule.slotTime(a), Schedule.slotTime(b)) + if (active) " \u25B6" else "",
                Fmt.duration(c, Duration.ofMinutes((b - a) * 30L)),
                active, past
            ))
        }
    }

    private fun row(c: Context, dot: Int, range: String, duration: String, active: Boolean, past: Boolean = false): RemoteViews {
        val r = RemoteViews(c.packageName, R.layout.widget_row)
        r.setInt(R.id.dot, "setColorFilter", dot)
        r.setTextViewText(R.id.range, range)
        r.setTextColor(R.id.range, if (active) Palette.WHITE else if (past) Palette.LABEL else Palette.GREY)
        r.setTextViewText(R.id.duration, duration)
        // these lists hold outages only, so the duration (or the present mark) is red; dimmer when it is over
        r.setTextColor(R.id.duration, if (past) 0xB0FFFFFF.toInt() and Palette.RED else Palette.RED)
        return r
    }

    private fun open(c: Context): PendingIntent = PendingIntent.getActivity(
        c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    // ---------------------------------------------------------------- the minute tick

    private fun tickIntent(c: Context) = PendingIntent.getBroadcast(
        c, 1, Intent(c, WidgetTickReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /**
     * An alarm at the start of the next minute. It is neither a waking alarm (while the screen is off nobody looks
     * at the widget, and the first thing after waking up is the overdue tick, so the widget is right when it is
     * seen) nor an exact one: a widget that is a few seconds late harms nobody, and exact alarms are kept for the
     * reminders, where the time matters.
     */
    private fun scheduleTick(c: Context) {
        val at = (System.currentTimeMillis() / 60_000 + 1) * 60_000 + 300
        c.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, at, tickIntent(c))
    }

    private fun cancelTick(c: Context) {
        c.getSystemService(AlarmManager::class.java).cancel(tickIntent(c))
    }
}
