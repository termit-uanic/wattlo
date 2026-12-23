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
import androidx.wear.protolayout.ProtoLayoutScope
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.TypeBuilders
import androidx.wear.protolayout.expression.DynamicBuilders
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicInstant
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.time.LocalDate
import java.time.Instant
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

    /** The radar tile: the ring that turns, "now" always at the top (see [TileRing.radar]). */
    protected open val radarMode = false

    /** The arc tile: the ribbon bent along the bottom edge (see [TileRing.arcRibbon]). */
    protected open val arcMode = false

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
        /** The system font is enlarged: the tile keeps only the lines that fit on a round screen. */
        val bigFont: Boolean,
        /** Width of one dash of the window row, in dp (smaller on a small screen). */
        val slotDp: Float,
    )

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        Refresh.ifStale(this)

        val days = Store.load(this, Settings.maybeIsOff(this))
        val err = Store.error(this)
        val fetched = Store.fetchedAt(this)
        val bigFont = requestParams.deviceConfiguration.fontScale > BIG_FONT_SCALE
        val o = Opts(
            // the name of the place is left out with a large font: the line would be cut at the top of the screen
            queue = Settings.queue(this) + Settings.mainLabel(this).let { if (it.isEmpty() || bigFont) "" else " · " + it.uppercase() },
            bigFont = bigFont,
            maybe = Store.loadMaybe(this),
            stale = Store.isStale(this),
            rings = Settings.tileRings(this),
            innerLabels = Settings.tileInnerLabels(this),
            showNext = Settings.tileShowNext(this),
            slotDp = Ribbon.slotWidthDp(requestParams.deviceConfiguration.screenWidthDp),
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
                            .setRoot(render(days, t, err, fetched, o, requestParams.scope))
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
                .setFreshnessIntervalMillis(FRESHNESS_MS)
                .setTileTimeline(timeline.build())
                .build()
        )
    }

    // ---------------------------------------------------------------- layout

    private fun render(
        days: Map<LocalDate, BooleanArray>,
        now: ZonedDateTime,
        err: String?,
        fetched: Long,
        o: Opts,
        scope: ProtoLayoutScope,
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
            .apply {
                if (st != null) addContent(halo(stateColor(st, now, o), scope))
                if (arcMode) TileRing.arcRibbon(Ribbon.watch(days, o.maybe, Settings.maybeIsOff(this@WattloTileService), now), if (o.bigFont) null else getString(R.string.tomorrow)).forEach { addContent(it) }
                else if (radarMode) radar(days, now, o).forEach { addContent(it) }
                else if (!lineMode) ring(days, now, o).forEach { addContent(it) }
            }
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

    private fun stateColor(st: Schedule.Status, now: ZonedDateTime, o: Opts): Int =
        when { Schedule.at(o.maybe, now) == true -> AMBER; st.off -> RED; else -> GREEN }

    /**
     * A soft glow of the state's colour behind the words, as on the phone. The picture is a white disc that fades to
     * nothing at its edge (tile_halo); the tint gives it the colour and the strength.
     */
    /** The glow disc; the scope registers it for the tile and versions it by its content. */
    private val haloResource: ResourceBuilders.ImageResource by lazy {
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(app.wattlo.R.drawable.tile_halo).build()
            ).build()
    }

    private fun halo(color: Int, scope: ProtoLayoutScope): LayoutElement {
        val top = lineMode || arcMode
        val (w, h) = if (top) 240f to 190f else 210f to 210f
        val image = LayoutElementBuilders.Image.Builder(scope)
            .setImageResource(haloResource).setWidth(dp(w)).setHeight(dp(h))
            .setContentScaleMode(LayoutElementBuilders.CONTENT_SCALE_MODE_FILL_BOUNDS)
            .setColorFilter(
                LayoutElementBuilders.ColorFilter.Builder().setTint(argb((HALO_STRENGTH shl 24) or (color and 0xFFFFFF))).build()
            )
            .build()
        return Box.Builder().setWidth(expand()).setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(if (top) LayoutElementBuilders.VERTICAL_ALIGN_TOP else LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setPadding(ModifiersBuilders.Padding.Builder().setTop(dp(if (top) 16f else 0f)).build()).build())
            .addContent(image)
            .build()
    }

    private fun radar(days: Map<LocalDate, BooleanArray>, now: ZonedDateTime, o: Opts): List<LayoutElement> =
        TileRing.radar(Ribbon.watch(days, o.maybe, Settings.maybeIsOff(this), now, extra = 1), now)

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
                        13f, GREY, lines = if (o.bigFont) 2 else 1
                    )
                )
            // how long the next phase lasts, as in the app: "then 1h without power" / "then 3h with power"
            st.nextLen?.takeIf { o.showNext && !o.bigFont }?.let {
                val len = (if (st.nextEndIsMinimum) "≥ " else "") + Fmt.duration(this, it)
                col.addContent(gap(1f))
                    .addContent(
                        text(getString(if (st.off) R.string.next_with_power else R.string.next_without_power, len), 12f, LABEL)
                    )
            }
        }

        if (lineMode && st != null) col.addContent(gap(5f)).addContent(ribbonBlock(days, now, o))

        // the age of fresh data is the first to go with a large font; the warning about old data stays
        if (fetched > 0 && !((arcMode || o.bigFont) && err == null && !o.stale)) {
            val t = java.time.Instant.ofEpochMilli(fetched).atZone(Schedule.ZONE)
            col.addContent(gap(3f))
                .addContent(
                    if (err != null || o.stale) {
                        val from = if (t.toLocalDate() == now.toLocalDate()) hhmm(t) else t.format(DDHHMM)
                        text(getString(R.string.tile_data_from, from), 10f, AMBER)
                    } else updatedLine(t, now, fetched)
                )
        }
        return Box.Builder()
            .setWidth(expand()).setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setPadding(
                        if (arcMode) ModifiersBuilders.Padding.Builder().setStart(dp(14f)).setEnd(dp(14f)).setTop(dp(10f)).setBottom(dp(62f)).build()
                        else ModifiersBuilders.Padding.Builder().setAll(dp(if (lineMode) 14f else TileRing.centerPaddingDp(if (radarMode) 1 else o.rings, o.innerLabels))).build()
                    )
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
        fun c(s: String) = DynamicString.constant(s)
        val dyn = c(pre).concat(durationText(dur))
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
                    .setSize(sp(if (arcMode) 30f else if (lineMode) 26f else TileRing.countdownSp(if (radarMode) 1 else o.rings, o.innerLabels)))
                    .setColor(argb(WHITE))
                    .setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
                    .build()
            )
            .build()
        return LayoutElementBuilders.Column.Builder().addContent(text).build()
    }

    /**
     * The ribbon of the line tile: the names of the days above, the dashes (over = dark, today = bright, tomorrow =
     * outlined inside a capsule, unknown = a frame; the height says the state without colour) and the hours below.
     * The current half hour is taller and outlined in white.
     */
    private fun ribbonBlock(days: Map<LocalDate, BooleanArray>, now: ZonedDateTime, o: Opts): LayoutElement {
        val w = Ribbon.watch(days, o.maybe, Settings.maybeIsOff(this), now)
        val n = w.slots.size
        val unit = o.slotDp + Ribbon.SLOT_GAP_DP
        val curIndex = w.nowPos.toInt()
        val cap = if (w.midnight in 0 until n) w.midnight else -1
        val capPad = 1f // inside the capsule: room for its border
        // x of the start of slot k, in dp from the left edge of the ribbon
        fun xOf(k: Int) = k * unit + if (cap in 0..k) capPad + 1f else 0f
        val width = xOf(n - 1) + o.slotDp + if (cap >= 0) capPad + 1f else 0f

        fun slotBox(i: Int): LayoutElement {
            val slot = w.slots[i]
            val cur = i == curIndex
            val base = BAR_DP * when (slot.role) { DialModel.Role.RED -> 1f; DialModel.Role.AMBER -> 0.78f; else -> 0.5f }
            val main = when (slot.role) { DialModel.Role.RED -> RED; DialModel.Role.AMBER -> AMBER; DialModel.Role.GREEN -> GREEN; DialModel.Role.NO_DATA -> NODATA }
            val dim = when (slot.role) { DialModel.Role.RED -> RED_DIM; DialModel.Role.AMBER -> Palette.AMBER_DIM; DialModel.Role.GREEN -> GREEN_DIM; DialModel.Role.NO_DATA -> Palette.NODATA_DIM }
            val m = ModifiersBuilders.Modifiers.Builder()
            val bg = { c: Int -> ModifiersBuilders.Background.Builder().setColor(argb(c)).setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(1.5f)).build()).build() }
            when (slot.kind) {
                Ribbon.Kind.PAST -> m.setBackground(bg(dim))
                Ribbon.Kind.TODAY -> m.setBackground(bg(main))
                Ribbon.Kind.TOMORROW -> m.setBackground(bg((main and 0x00FFFFFF) or 0x2E000000))
                    .setBorder(ModifiersBuilders.Border.Builder().setWidth(dp(1f)).setColor(argb(main)).build())
                // an empty rounded frame: the nearly clear background carries the corner radius that the border follows
                Ribbon.Kind.UNKNOWN -> m.setBackground(bg((NODATA and 0x00FFFFFF) or 0x01000000))
                    .setBorder(ModifiersBuilders.Border.Builder().setWidth(dp(1f)).setColor(argb(NODATA)).build())
            }
            if (cur) m.setBorder(ModifiersBuilders.Border.Builder().setWidth(dp(1.5f)).setColor(argb(WHITE)).build())
            return Box.Builder().setWidth(dp(o.slotDp)).setHeight(dp(base + if (cur) 4f else 0f)).setModifiers(m.build()).build()
        }

        fun slotsRow(from: Int, to: Int): Row {
            val row = Row.Builder().setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_BOTTOM)
            for (i in from until to) {
                if (i > from) row.addContent(Spacer.Builder().setWidth(dp(Ribbon.SLOT_GAP_DP)).build())
                row.addContent(slotBox(i))
            }
            return row.build()
        }

        val bar = Row.Builder().setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_BOTTOM)
        if (cap < 0) bar.addContent(slotsRow(0, n)) else {
            bar.addContent(slotsRow(0, cap)).addContent(Spacer.Builder().setWidth(dp(Ribbon.SLOT_GAP_DP)).build())
            val known = w.tomorrowKnown
            val tint = if (known) 0x1A60A5FA else 0x08FFFFFF
            val edge = if (known) 0x6160A5FA else 0x2EFFFFFF
            bar.addContent(
                Box.Builder().setHeight(dp(BAR_DP + 6f)).setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_BOTTOM)
                    .setModifiers(
                        ModifiersBuilders.Modifiers.Builder()
                            .setPadding(ModifiersBuilders.Padding.Builder().setStart(dp(capPad)).setEnd(dp(capPad)).setBottom(dp(2f)).build())
                            .setBackground(ModifiersBuilders.Background.Builder().setColor(argb(tint)).setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(5f)).build()).build())
                            .setBorder(ModifiersBuilders.Border.Builder().setWidth(dp(1f)).setColor(argb(edge)).build())
                            .build()
                    )
                    .addContent(slotsRow(cap, n))
                    .build()
            )
        }

        // the names of the days with a line under each
        val parts = ArrayList<Triple<Int, Int, Int>>() // from, to, 0 yesterday / 1 today / 2 tomorrow
        if (w.todayStart > 0) parts += Triple(0, w.todayStart, 0)
        parts += Triple(maxOf(w.todayStart, 0), if (cap >= 0) cap else n, 1)
        if (cap >= 0) parts += Triple(cap, n, 2)
        val names = Row.Builder()
        val lines = Row.Builder()
        for ((from, to, day) in parts) {
            val partW = xOf(to - 1) + o.slotDp - xOf(from) + (if (day == 2) 2 * capPad + 2f else 0f)
            val shown = partW >= 52f
            val color = when (day) { 0 -> NODATA; 1 -> GREY; else -> Palette.TOMORROW_LIGHT }
            val label = getString(when (day) { 0 -> R.string.yesterday; 1 -> R.string.today; else -> if (!w.tomorrowKnown && partW > 110f) R.string.tomorrow_expected else R.string.tomorrow })
            names.addContent(
                Box.Builder().setWidth(dp(partW)).setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
                    .addContent(if (shown) text(label, 10f, color, bold = true) else Spacer.Builder().setWidth(dp(1f)).build()).build()
            )
            lines.addContent(
                Box.Builder().setWidth(dp(partW - 2f)).setHeight(dp(1.5f))
                    .setModifiers(ModifiersBuilders.Modifiers.Builder().setBackground(ModifiersBuilders.Background.Builder().setColor(argb(if (shown) color else NODATA_LINE)).build()).build()).build()
            ).addContent(Spacer.Builder().setWidth(dp(2f)).build())
        }

        // the hours under the dashes, at the places where the hour really is
        val ticks = Row.Builder()
        var cursor = 0f
        for ((k, hour) in DayLine.hourTicks(w.start, n, 3)) {
            val center = xOf(k) - Ribbon.SLOT_GAP_DP / 2f
            val left = center - 9f
            // with a large font the outermost hours would reach over the round edge
            val margin = if (o.bigFont) 26f else 8f
            if (left < cursor || center < margin || center > width - margin) continue
            ticks.addContent(Spacer.Builder().setWidth(dp(left - cursor)).build())
            ticks.addContent(
                Box.Builder().setWidth(dp(18f)).setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(text("%02d".format(hour), 10f, if (hour == 0) Palette.TOMORROW_LIGHT else LABEL, bold = hour == 0)).build()
            )
            cursor = left + 18f
        }

        return Column.Builder().setWidth(dp(width)).setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
            .addContent(names.build()).addContent(lines.build()).addContent(gap(3f))
            .addContent(bar.build()).addContent(gap(1f)).addContent(ticks.build())
            .build()
    }

    private fun hhmm(t: ZonedDateTime): String =
        if (t.hour == 0 && t.minute == 0 && t.toLocalDate() != ZonedDateTime.now(Schedule.ZONE).toLocalDate())
            "24:00" else t.format(HHMM)

    /** "2h 17m" / "5h" / "34m" (localized units) from a dynamic duration, whole minutes. */
    private fun durationText(dur: DynamicBuilders.DynamicDuration): DynamicString {
        val h = dur.toIntHours()
        val m = dur.minutesPart
        fun c(s: String) = DynamicString.constant(s)
        val unitH = getString(R.string.unit_h)
        val unitM = getString(R.string.unit_m)
        return DynamicString.onCondition(h.gte(1))
            .use(
                DynamicString.onCondition(m.lt(1))
                    .use(h.format().concat(c(unitH)))
                    .elseUse(h.format().concat(c("$unitH ")).concat(m.format()).concat(c(unitM)))
            )
            .elseUse(m.format().concat(c(unitM)))
    }

    /**
     * "updated 7m ago" with "(18:22)" under it, as two texts: the age is a dynamic expression, so it keeps counting inside a
     * half-hour layout (older renderers without support show the static value as of the layout start), the clock time is
     * constant. One text with a line break showed only its first line on the watch. The string template must put the age
     * first and the clock time on the second line (it does in every language).
     */
    private fun updatedLine(t: ZonedDateTime, now: ZonedDateTime, fetchedMs: Long): LayoutElement {
        val m1 = "\u0001"
        val m2 = "\u0002"
        val clock = hhmm(t)
        val lines = getString(R.string.tile_updated_age, m1, m2).split("\n")
        val first = lines.first()
        val second = lines.drop(1).joinToString("\n").replace(m2, clock)
        val (pre, post) = first.split(m1).let { it[0] to it.getOrElse(1) { "" } }
        val (agoPre, agoPost) = getString(R.string.ago_fmt, m1).split(m1).let { it[0] to it.getOrElse(1) { "" } }
        fun c(s: String) = DynamicString.constant(s)
        val age = DynamicInstant.withSecondsPrecision(Instant.ofEpochMilli(fetchedMs))
            .durationUntil(DynamicInstant.platformTimeWithSecondsPrecision())
        val dyn = c(pre).concat(
            DynamicString.onCondition(age.toIntMinutes().lt(1))
                .use(c(getString(R.string.ago_now)))
                .elseUse(c(agoPre).concat(durationText(age)).concat(c(agoPost)))
        ).concat(c(post))
        val fallback = pre + Fmt.ago(this, java.time.Duration.between(t, now)) + post
        val style = FontStyle.Builder().setSize(sp(10f)).setColor(argb(LABEL)).build()
        val ageText = Text.Builder()
            .setText(TypeBuilders.StringProp.Builder(fallback).setDynamicValue(dyn).build())
            .setLayoutConstraintsForDynamicText(
                TypeBuilders.StringLayoutConstraint.Builder(
                    pre + getString(R.string.ago_fmt, getString(R.string.duration_hm, 2, 59)) + post
                ).setAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER).build()
            )
            .setMaxLines(1)
            .setFontStyle(style)
            .build()
        val col = Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER).addContent(ageText)
        if (second.isNotEmpty()) col.addContent(Text.Builder().setText(second).setMaxLines(1).setFontStyle(style).build())
        return col.build()
    }

    private fun gap(h: Float): LayoutElement = Spacer.Builder().setHeight(dp(h)).build()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, lines: Int = 1): LayoutElement =
        Text.Builder()
            .setText(s)
            .setMaxLines(lines)
            .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
            .setFontStyle(
                FontStyle.Builder()
                    .setSize(sp(size))
                    .setColor(argb(color))
                    .apply { if (bold) setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD) }
                    .build()
            )
            .build()

    private companion object {

        /** A system font scale above this counts as large (the system steps are 1.0, 1.06, 1.12, 1.18, 1.24). */
        const val BIG_FONT_SCALE = 1.1f
        /** How strong the glow is at its centre (of 255); weaker than on the phone because the screen is AMOLED. */
        private const val HALO_STRENGTH = 0x40
        /** Height of the tallest dash (an outage) of the ribbon, in dp. */
        const val BAR_DP = 22f
        const val NODATA_LINE = 0xFF22262B.toInt()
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
