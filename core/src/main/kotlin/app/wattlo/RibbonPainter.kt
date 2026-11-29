package app.wattlo

import android.annotation.SuppressLint
import app.wattlo.core.R
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.View

/**
 * How a ribbon is drawn. [heightCoding] makes the state readable without colour: an outage is a tall bar, power a low
 * one, a switching (yellow) slot in between.
 */
class RibbonStyle(
    val barDp: Float,
    val labelSp: Float = 11f,
    val heightCoding: Boolean = true,
    val chips: Boolean = true,
    val ticks: Boolean = true,
    val tickEveryHours: Int = 3,
)

/**
 * Draws a [Ribbon.Window] on a canvas: dashes for the slots, the capsule of tomorrow, the midnight line, the day
 * names above, the hours below and the white mark of "now". Used by [RibbonView] and, on a bitmap, by the widgets.
 */
class RibbonPainter(private val c: Context) {
    private val dm = c.resources.displayMetrics
    private fun dp(v: Float) = v * dm.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, dm)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val tri = Path()
    // kept: a new effect on every frame would be garbage for nothing
    private val dashed = DashPathEffect(floatArrayOf(dp(2f), dp(2f)), 0f)
    private val dotted = DashPathEffect(floatArrayOf(dp(1f), dp(3f)), 0f)

    private val today = c.getString(R.string.today)
    private val tomorrow = c.getString(R.string.tomorrow)
    private val tomorrowSoon = c.getString(R.string.tomorrow_expected)
    private val yesterday = c.getString(R.string.yesterday)

    /** Height of the whole ribbon with the day names above and the hours below, in pixels. */
    fun height(s: RibbonStyle): Float = band(s) + dp(s.barDp) + dp(5f) + (if (s.ticks) sp(s.labelSp) + dp(4f) else 0f)

    private fun band(s: RibbonStyle) = if (s.chips) sp(s.labelSp) + dp(16f) else dp(9f)

    fun draw(canvas: Canvas, w: Ribbon.Window, left: Float, top: Float, width: Float, s: RibbonStyle) {
        val n = w.slots.size
        if (n == 0 || width <= 0f) return
        val sw = width / n
        val barTop = top + band(s)
        val barH = dp(s.barDp)
        val barBottom = barTop + barH
        val gap = minOf(dp(1.5f), sw * 0.2f)
        val radius = minOf(sw / 2f - 0.5f, dp(3f)).coerceAtLeast(1f)
        val known = w.tomorrowKnown

        // the capsule of tomorrow behind its dashes
        if (w.midnight in 0 until n) {
            val x0 = left + w.midnight * sw
            box.set(x0, barTop - dp(4f), left + width, barBottom + dp(4f))
            fill.style = Paint.Style.FILL
            fill.color = if (known) 0x1A60A5FA else 0x08FFFFFF
            canvas.drawRoundRect(box, dp(6f), dp(6f), fill)
            line.strokeWidth = dp(1f)
            line.color = if (known) 0x6160A5FA else 0x2EFFFFFF
            line.pathEffect = if (known) null else dashed
            canvas.drawRoundRect(box, dp(6f), dp(6f), line)
            line.pathEffect = null
        }

        for (i in 0 until n) {
            val slot = w.slots[i]
            val h = barH * heightFraction(slot.role, s.heightCoding)
            box.set(left + i * sw + gap / 2f, barBottom - h, left + (i + 1) * sw - gap / 2f, barBottom)
            drawSlot(canvas, slot, radius, s)
        }

        if (w.midnight in 0 until n) {
            val x = left + w.midnight * sw
            line.strokeWidth = dp(1.5f)
            line.color = Palette.TOMORROW
            canvas.drawLine(x, barTop - dp(6f), x, barBottom + dp(4f), line)
        }

        if (s.ticks) drawTicks(canvas, w, left, width, sw, barBottom, s)
        if (s.chips) drawChips(canvas, w, left, sw, barTop, s)

        // now: a white line with a small triangle on top
        val px = (left + w.nowPos * sw).coerceIn(left + dp(2f), left + width - dp(2f))
        fill.style = Paint.Style.FILL
        fill.color = Palette.WHITE
        tri.rewind()
        tri.moveTo(px - dp(4f), barTop - dp(8f))
        tri.lineTo(px + dp(4f), barTop - dp(8f))
        tri.lineTo(px, barTop - dp(2f))
        tri.close()
        canvas.drawPath(tri, fill)
        line.strokeWidth = dp(2.5f)
        line.strokeCap = Paint.Cap.ROUND
        line.color = Palette.WHITE
        canvas.drawLine(px, barTop - dp(2f), px, barBottom + dp(3f), line)
        line.strokeCap = Paint.Cap.BUTT
    }

    private fun heightFraction(role: DialModel.Role, coding: Boolean): Float = if (!coding) 1f else when (role) {
        DialModel.Role.RED -> 1f
        DialModel.Role.AMBER -> 0.78f
        else -> 0.5f
    }

    private fun main(role: DialModel.Role) = when (role) {
        DialModel.Role.RED -> Palette.RED
        DialModel.Role.AMBER -> Palette.AMBER
        DialModel.Role.GREEN -> Palette.GREEN
        DialModel.Role.NO_DATA -> Palette.NODATA
    }

    private fun dim(role: DialModel.Role) = when (role) {
        DialModel.Role.RED -> Palette.RED_DIM
        DialModel.Role.AMBER -> Palette.AMBER_DIM
        DialModel.Role.GREEN -> Palette.GREEN_DIM
        DialModel.Role.NO_DATA -> Palette.NODATA_DIM
    }

    /** One dash in [box]: over = dark, today = bright, tomorrow = outlined, unknown = dashed frame. */
    private fun drawSlot(canvas: Canvas, slot: Ribbon.Slot, radius: Float, s: RibbonStyle) {
        when (slot.kind) {
            Ribbon.Kind.PAST -> {
                fill.style = Paint.Style.FILL
                fill.color = dim(slot.role)
                canvas.drawRoundRect(box, radius, radius, fill)
            }
            Ribbon.Kind.TODAY -> {
                fill.style = Paint.Style.FILL
                fill.color = main(slot.role)
                canvas.drawRoundRect(box, radius, radius, fill)
            }
            Ribbon.Kind.TOMORROW -> {
                fill.style = Paint.Style.FILL
                fill.color = (main(slot.role) and 0x00FFFFFF) or (46 shl 24)
                canvas.drawRoundRect(box, radius, radius, fill)
                line.strokeWidth = dp(1.2f)
                line.color = main(slot.role)
                canvas.drawRoundRect(box, radius, radius, line)
            }
            Ribbon.Kind.UNKNOWN -> {
                line.strokeWidth = dp(1f)
                line.color = Palette.NODATA
                line.pathEffect = dashed
                canvas.drawRoundRect(box, radius, radius, line)
                line.pathEffect = null
            }
        }
    }

    private fun drawTicks(canvas: Canvas, w: Ribbon.Window, left: Float, width: Float, sw: Float, barBottom: Float, s: RibbonStyle) {
        text.textSize = sp(s.labelSp)
        text.textAlign = Paint.Align.CENTER
        val base = barBottom + sp(s.labelSp) + dp(3f)
        for ((k, hour) in DayLine.hourTicks(w.start, w.slots.size, s.tickEveryHours)) {
            val x = left + k * sw
            if (x < left + dp(8f) || x > left + width - dp(8f)) continue
            text.color = if (hour == 0) Palette.TOMORROW_LIGHT else Palette.LABEL
            text.isFakeBoldText = hour == 0
            canvas.drawText("%02d".format(hour), x, base, text)
        }
        text.isFakeBoldText = false
    }

    /** The names of the days above the ribbon, each with a line under it; a name that does not fit is left out. */
    private fun drawChips(canvas: Canvas, w: Ribbon.Window, left: Float, sw: Float, barTop: Float, s: RibbonStyle) {
        val n = w.slots.size
        val parts = ArrayList<Triple<Int, Int, Int>>() // from, to, 0 = yesterday, 1 = today, 2 = tomorrow
        val todayFrom = if (w.todayStart > 0) w.todayStart else 0
        if (w.todayStart > 0) parts += Triple(0, w.todayStart, 0)
        parts += Triple(todayFrom, if (w.midnight in 0 until n) w.midnight else n, 1)
        if (w.midnight in 0 until n) parts += Triple(w.midnight, n, 2)
        text.textSize = sp(s.labelSp)
        text.textAlign = Paint.Align.LEFT
        text.isFakeBoldText = true
        for ((from, to, day) in parts) {
            val x0 = left + from * sw
            val x1 = left + to * sw
            if (x1 - x0 < dp(56f)) continue
            val soon = day == 2 && !w.tomorrowKnown
            val label = when (day) { 0 -> yesterday; 1 -> today; else -> if (soon && x1 - x0 > dp(120f)) tomorrowSoon else tomorrow }
            text.color = when (day) { 0 -> Palette.NODATA; 1 -> Palette.GREY; else -> if (soon) Palette.LABEL else Palette.TOMORROW_LIGHT }
            canvas.drawText(label, x0 + dp(if (from == 0) 1f else 5f), barTop - dp(14f), text)
            line.strokeWidth = dp(1.5f)
            line.color = when (day) { 0 -> Palette.NODATA; 1 -> Palette.GREY; else -> if (soon) Palette.LABEL else Palette.TOMORROW }
            if (day == 2) { line.pathEffect = dotted; line.strokeCap = Paint.Cap.ROUND }
            canvas.drawLine(x0 + dp(1f), barTop - dp(10f), x1 - dp(1f), barTop - dp(10f), line)
            line.pathEffect = null
            line.strokeCap = Paint.Cap.BUTT
        }
        text.isFakeBoldText = false
    }
}

/** What a [RibbonView] shows: the window and the sentence a screen reader says instead of the picture. */
class RibbonData(val window: Ribbon.Window, val description: String)

/** The ribbon as a view; its width is whatever the parent gives, the height follows from [RibbonStyle]. */
@SuppressLint("ViewConstructor") // only ever created from code, with its data
class RibbonView(c: Context, private var data: RibbonData, private val style: RibbonStyle) : View(c) {
    private val painter = RibbonPainter(c)

    init {
        contentDescription = data.description
    }

    fun setData(d: RibbonData) {
        data = d
        contentDescription = d.description
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(suggestedMinimumWidth, widthMeasureSpec), painter.height(style).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        painter.draw(canvas, data.window, 0f, 0f, width.toFloat(), style)
    }
}

/** The ribbon said in words: the outages of today and of tomorrow, for a screen reader. */
object RibbonText {
    fun describe(
        c: Context, days: Map<java.time.LocalDate, BooleanArray>, maybe: Map<java.time.LocalDate, BooleanArray>,
        yellowAsOutage: Boolean, now: java.time.ZonedDateTime,
    ): String {
        val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        val parts = ArrayList<String>()
        if (days[today] != null) {
            val r = Ribbon.outageRanges(Ribbon.periods(days[today], maybe[today], yellowAsOutage))
            parts += if (r.isEmpty()) c.getString(R.string.ribbon_today_ok) else c.getString(R.string.ribbon_today_off, r.joinToString(", "))
        }
        if (days[tomorrow] != null) {
            val r = Ribbon.outageRanges(Ribbon.periods(days[tomorrow], maybe[tomorrow], yellowAsOutage))
            parts += if (r.isEmpty()) c.getString(R.string.ribbon_tomorrow_ok) else c.getString(R.string.ribbon_tomorrow_off, r.joinToString(", "))
        } else parts += c.getString(R.string.ribbon_tomorrow_none)
        return parts.joinToString(" ")
    }
}
