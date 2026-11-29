package app.wattlo

import app.wattlo.core.R
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.TypeBuilders
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicInstant
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Tile: a 24-hour ring around the edge (see [TileRing]); queue, status and countdown in the centre.
 * Timeline: a layout per half hour (~3 h ahead); the countdown is dynamic text computed by the watch.
 * [WattloLineTileService] is the same tile with a 12-hour line under the countdown instead of the ring.
 */
open class WattloTileService : TileService() {
    /** The line tile: a window of 12 hours as a row of dashes in the middle, no ring. */
    protected open val lineMode = false

    /**
     * What one request looks like. It is read once in [onTileRequest] and passed down, not kept in fields of the
     * service: the two tiles and their timelines must not see each other's half-written values.
     */
    private class Opts(
        val queue: String,
        val maybe: Map<LocalDate, BooleanArray>,
        val stale: Boolean,
        val rings: Int,
        val innerLabels: Boolean,
        val showNext: Boolean,
        /** Width of one dash of the window row, in dp (smaller on a small screen). */
        val slotDp: Float,
    )

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        Refresh.ifStale(this)

        val days = Store.load(this, Settings.maybeIsOff(this))
        val err = Store.error(this)
        val fetched = Store.fetchedAt(this)
        val o = Opts(
            queue = Settings.queue(this) + Settings.mainLabel(this).let { if (it.isEmpty()) "" else " · " + it.uppercase() },
            maybe = Store.loadMaybe(this),
            stale = Store.isStale(this),
            rings = Settings.tileRings(this),
            innerLabels = Settings.tileInnerLabels(this),
            showNext = Settings.tileShowNext(this),
            slotDp = DayLine.slotWidthDp(requestParams.deviceConfiguration.screenWidthDp),
        )
        val start = ZonedDateTime.now(Schedule.ZONE).truncatedTo(ChronoUnit.MINUTES)
        // Half-hour slot boundaries: within a slot only the countdown changes, and the watch computes it.
        val firstBoundary = start.truncatedTo(ChronoUnit.HOURS).plusMinutes(if (start.minute >= 30) 60 else 30)
        val bounds = listOf(start) + List(TIMELINE_SLOTS) { firstBoundary.plusMinutes(30L * it) }

        val timeline = TimelineBuilders.Timeline.Builder()
        for (i in 0 until bounds.size - 1) {
            val t = bounds[i]
            timeline.addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setLayout(
                        LayoutElementBuilders.Layout.Builder()
                            .setRoot(render(days, t, err, fetched, o))
                            .build()
                    )
                    .setValidity(
                        TimelineBuilders.TimeInterval.Builder()
                            .setStartMillis(t.toInstant().toEpochMilli())
                            .setEndMillis(bounds[i + 1].toInstant().toEpochMilli())
                            .build()
                    )
                    .build()
            )
        }

        return Futures.immediateFuture(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RES_VERSION)
                .setFreshnessIntervalMillis(FRESHNESS_MS)
                .setTileTimeline(timeline.build())
                .build()
        )
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest
    ): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion(RES_VERSION).build())

    // ---------------------------------------------------------------- layout

    private fun render(
        days: Map<LocalDate, BooleanArray>,
        now: ZonedDateTime,
        err: String?,
        fetched: Long,
        o: Opts,
    ): LayoutElement {
        val st = Schedule.status(days, now)
        return Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(
                        ModifiersBuilders.Clickable.Builder()
                            .setId("open")
                            .setOnClick(
                                ActionBuilders.LaunchAction.Builder()
                                    .setAndroidActivity(
                                        ActionBuilders.AndroidActivity.Builder()
                                            .setPackageName(packageName)
                                            .setClassName(MainActivity::class.java.name)
                                            .build()
                                    )
                                    .build()
                            )
                            .build()
                    )
                    .build()
            )
            .apply { if (!lineMode) ring(days, now, o).forEach { addContent(it) } }
            .addContent(center(days, st, now, err, fetched, o))
            .build()
    }

    /**
     * The day around the tile (one ring of 24 h or two of 12 h, by the setting): slots that are over are dark,
     * yellow slots follow the "yellow slots" setting.
     */
    private fun ring(days: Map<LocalDate, BooleanArray>, now: ZonedDateTime, o: Opts): List<LayoutElement> {
        val date = now.toLocalDate()
        val minute = now.hour * 60 + now.minute
        return TileRing.layers(
            o.rings, days[date], o.maybe[date], Schedule.slotOf(now), Settings.maybeIsOff(this),
            date, minute, DialModel.hourOf(minute), o.innerLabels
        )
    }

    private fun center(
        days: Map<LocalDate, BooleanArray>,
        st: Schedule.Status?,
        now: ZonedDateTime,
        err: String?,
        fetched: Long,
        o: Opts,
    ): LayoutElement {
        val col = Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text(getString(R.string.queue_upper, o.queue), 11f, LABEL, bold = true))
            .addContent(gap(3f))

        if (st == null) {
            col.addContent(text(getString(R.string.no_data_upper), 13f, GREY, bold = true))
                .addContent(gap(4f))
                .addContent(
                    text(
                        getString(if (err != null) R.string.tile_update_failed else R.string.tile_updating),
                        12f, LABEL
                    )
                )
                .addContent(gap(2f))
                .addContent(text(getString(R.string.tile_tap_to_open), 11f, LABEL))
        } else {
            val switching = Schedule.at(o.maybe, now) == true
            val color = when { switching -> AMBER; st.off -> RED; else -> GREEN }
            val title = getString(
                when { switching -> R.string.state_switching_upper; st.off -> R.string.state_off_upper; else -> R.string.state_on_upper }
            )
            col.addContent(text(title, 13f, color, bold = true))
                .addContent(gap(2f))
                .addContent(
                    countdown(st, now, o)
                )
            if (lineMode) col.addContent(gap(6f)).addContent(windowRow(days, now, o)).addContent(gap(2f)).addContent(windowTicks(now, o))
            col.addContent(gap(2f))
                .addContent(
                    text(
                        getString(
                            when {
                                st.changeIsMinimum -> R.string.until_no_change
                                st.off -> R.string.power_on_at
                                else -> R.string.power_off_at
                            },
                            hhmm(st.changeAt)
                        ),
                        13f, GREY
                    )
                )
            // how long the next phase lasts, as in the app: "then 1h without power" / "then 3h with power"
            st.nextLen?.takeIf { o.showNext && !lineMode }?.let {
                val len = (if (st.nextEndIsMinimum) "≥ " else "") + Fmt.duration(this, it)
                col.addContent(gap(1f))
                    .addContent(
                        text(getString(if (st.off) R.string.next_with_power else R.string.next_without_power, len), 12f, LABEL)
                    )
            }
        }

        if (fetched > 0) {
            val t = java.time.Instant.ofEpochMilli(fetched).atZone(Schedule.ZONE)
            col.addContent(gap(3f))
                .addContent(
                    if (err != null || o.stale) {
                        val from = if (t.toLocalDate() == now.toLocalDate()) hhmm(t) else t.format(DDHHMM)
                        text(getString(R.string.tile_data_from, from), 10f, AMBER)
                    } else text(getString(R.string.tile_updated, hhmm(t)), 10f, LABEL)
                )
        }
        return Box.Builder()
            .setWidth(expand()).setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setPadding(ModifiersBuilders.Padding.Builder().setAll(dp(if (lineMode) 14f else TileRing.centerPaddingDp(o.rings, o.innerLabels))).build())
                    .build()
            )
            .addContent(col.build())
            .build()
    }

    /**
     * Large "2h 17m" / "5h" / "34m" countdown (localized units) as dynamic text (minutes rounded up, +59 s).
     * Older renderers without support show the static value as of the layout start.
     */
    private fun countdown(st: Schedule.Status, now: ZonedDateTime, o: Opts): LayoutElement {
        val pre = if (st.changeIsMinimum) "≥ " else ""
        val dur = DynamicInstant.platformTimeWithSecondsPrecision()
            .durationUntil(DynamicInstant.withSecondsPrecision(st.changeAt.toInstant().plusSeconds(59)))
        val h = dur.toIntHours()
        val m = dur.minutesPart
        fun c(s: String) = DynamicString.constant(s)
        val unitH = getString(R.string.unit_h)
        val unitM = getString(R.string.unit_m)
        val dyn = c(pre).concat(
            DynamicString.onCondition(h.gte(1))
                .use(
                    DynamicString.onCondition(m.lt(1))
                        .use(h.format().concat(c(unitH)))
                        .elseUse(h.format().concat(c("$unitH ")).concat(m.format()).concat(c(unitM)))
                )
                .elseUse(m.format().concat(c(unitM)))
        )
        val fallback = pre + Fmt.duration(this, st.remaining(now).plusSeconds(59))
        val text = Text.Builder()
            .setText(TypeBuilders.StringProp.Builder(fallback).setDynamicValue(dyn).build())
            .setLayoutConstraintsForDynamicText(
                TypeBuilders.StringLayoutConstraint.Builder("≥ " + getString(R.string.duration_hm, 23, 59))
                    .setAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
                    .build()
            )
            .setMaxLines(1)
            .setFontStyle(
                FontStyle.Builder()
                    .setSize(sp(if (lineMode) 30f else TileRing.countdownSp(o.rings, o.innerLabels)))
                    .setColor(argb(WHITE))
                    .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                    .build()
            )
            .build()
        return LayoutElementBuilders.Column.Builder().addContent(text).build()
    }

    /**
     * The 12-hour window as dashes, 3 h behind now and 9 h ahead (a whole day would be too thin on a watch): what is
     * over is dark and the dash of the current half hour is taller and outlined in white.
     */
    private fun windowRow(days: Map<LocalDate, BooleanArray>, now: ZonedDateTime, o: Opts): LayoutElement {
        val roles = DayLine.windowRoles(days, o.maybe, Settings.maybeIsOff(this), now)
        val row = Row.Builder().setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
        for ((i, role) in roles.withIndex()) {
            val past = i < DayLine.WINDOW_BEFORE
            val cur = i == DayLine.WINDOW_BEFORE
            val color = when (role) {
                DialModel.Role.RED -> if (past) RED_DIM else RED
                DialModel.Role.AMBER -> if (past) Palette.AMBER_DIM else AMBER
                DialModel.Role.GREEN -> if (past) GREEN_DIM else GREEN
                DialModel.Role.NO_DATA -> NODATA
            }
            if (i > 0) row.addContent(Spacer.Builder().setWidth(dp(1f)).build())
            row.addContent(
                Box.Builder().setWidth(dp(o.slotDp)).setHeight(dp(if (cur) 26f else 20f))
                    .setModifiers(
                        ModifiersBuilders.Modifiers.Builder()
                            .setBackground(
                                ModifiersBuilders.Background.Builder().setColor(argb(color))
                                    .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(2f)).build()).build()
                            )
                            .apply {
                                if (cur) setBorder(ModifiersBuilders.Border.Builder().setWidth(dp(1.5f)).setColor(argb(WHITE)).build())
                            }
                            .build()
                    )
                    .build()
            )
        }
        return row.build()
    }

    /**
     * The times under the window: its start, middle and end. The window starts at a half hour as often as at a whole
     * one, and a label is only true where it stands: those times are written with their minutes ("18:30").
     */
    private fun windowTicks(now: ZonedDateTime, o: Opts): LayoutElement {
        val first = DayLine.windowStart(now)
        fun h(k: Int) = text(DayLine.tickLabel(first.plusMinutes(30L * k)), 10f, LABEL)
        return Row.Builder().setWidth(dp(DayLine.WINDOW_SLOTS * o.slotDp + (DayLine.WINDOW_SLOTS - 1) * DayLine.SLOT_GAP_DP))
            .addContent(h(0))
            .addContent(Spacer.Builder().setWidth(expand()).build())
            .addContent(h(12))
            .addContent(Spacer.Builder().setWidth(expand()).build())
            .addContent(h(DayLine.WINDOW_SLOTS))
            .build()
    }

    private fun hhmm(t: ZonedDateTime): String =
        if (t.hour == 0 && t.minute == 0 && t.toLocalDate() != ZonedDateTime.now(Schedule.ZONE).toLocalDate())
            "24:00" else t.format(HHMM)

    private fun gap(h: Float): LayoutElement = Spacer.Builder().setHeight(dp(h)).build()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false): LayoutElement =
        Text.Builder()
            .setText(s)
            .setMaxLines(1)
            .setFontStyle(
                FontStyle.Builder()
                    .setSize(sp(size))
                    .setColor(argb(color))
                    .apply { if (bold) setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD) }
                    .build()
            )
            .build()

    private companion object {
        const val RES_VERSION = "4"
        /**
         * Half-hour layouts ahead (~6 h). A layout per slot is needed because the strip shifts every 30 min,
         * so a longer timeline means fewer tile rebuilds; real changes of the data call requestUpdate().
         */
        const val TIMELINE_SLOTS = 12
        /** The system re-requests the tile at most this often (it only has to outlive the data refresh job). */
        const val FRESHNESS_MS = 60 * 60_000L
        val DDHHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
        val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        const val GREEN = Palette.GREEN
        const val GREEN_DIM = Palette.GREEN_DIM
        const val RED = Palette.RED
        const val RED_DIM = Palette.RED_DIM
        const val NODATA = Palette.NODATA
        const val NODATA_DIM = Palette.NODATA_DIM
        const val GREY = Palette.GREY
        const val LABEL = Palette.LABEL
        const val AMBER = Palette.AMBER
        const val WHITE = Palette.WHITE
    }
}
