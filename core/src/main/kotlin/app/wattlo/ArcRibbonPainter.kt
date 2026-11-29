package app.wattlo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import app.wattlo.core.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** How the arc ribbon is drawn: [barDp] is the height of the tallest dash (an outage). */
class ArcRibbonStyle(val barDp: Float, val labelSp: Float = 11f, val heightCoding: Boolean = true)

/**
 * The ribbon bent along the bottom of a round screen (the watch app): the dashes stand on the arc, an outage reaches
 * towards the middle of the screen, the hours are written inside. Angles are in degrees, clockwise from 3 o'clock, so
 * the bottom of the circle is 90° and the left end of the ribbon is the larger angle.
 */
class ArcRibbonPainter(private val c: Context) {
    private val dm = c.resources.displayMetrics
    private fun dp(v: Float) = v * dm.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, dm)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val box = RectF()
    private val oval = RectF()
    private val tomorrow = c.getString(R.string.tomorrow).lowercase()

    /** Half of the angle the ribbon covers: about 2° per slot, never more than 76°. */
    fun halfSpan(count: Int): Float = min(76f, count * 2.1f)

    /** Height of a view of [width] pixels that holds the ribbon; [radius] is where the arc is. */
    fun radius(width: Float): Float = width / 2f - dp(8f)

    /** Where the centre of the circle is, from the top of the view, so that the highest label is just inside it. */
    fun centerY(width: Float, count: Int, s: ArcRibbonStyle): Float {
        val r = radius(width)
        val cosSpan = cos(Math.toRadians(halfSpan(count).toDouble())).toFloat()
        return dp(6f) + sp(s.labelSp) - (r - dp(s.barDp) - dp(34f)) * cosSpan
    }

    fun height(width: Float, count: Int, s: ArcRibbonStyle): Float = centerY(width, count, s) + radius(width) + dp(6f)

    private fun px(cx: Float, r: Float, a: Float) = cx + r * cos(Math.toRadians(a.toDouble())).toFloat()
    private fun py(cy: Float, r: Float, a: Float) = cy + r * sin(Math.toRadians(a.toDouble())).toFloat()

    fun draw(canvas: Canvas, w: Ribbon.Window, cx: Float, cy: Float, r: Float, s: ArcRibbonStyle) {
        val n = w.slots.size
        if (n == 0) return
        val span = halfSpan(n)
        val step = 2f * span / n
        val barH = dp(s.barDp)
        val known = w.tomorrowKnown

        // the capsule of tomorrow: a tinted band behind its dashes with a thin border, dashed while it is unknown
        if (w.midnight in 0 until n) {
            val aStart = 90f + span - w.midnight * step
            val aEnd = 90f + span - n * step
            val mid = r - barH / 2f
            oval.set(cx - mid, cy - mid, cx + mid, cy + mid)
            line.strokeWidth = barH + dp(10f)
            line.color = if (known) 0x1C60A5FA else 0x0AFFFFFF
            canvas.drawArc(oval, aEnd, aStart - aEnd, false, line)
            line.strokeWidth = dp(1f)
            line.color = if (known) 0x6160A5FA else 0x2EFFFFFF
            for (rr in floatArrayOf(r + dp(5f), r - barH - dp(5f))) {
                oval.set(cx - rr, cy - rr, cx + rr, cy + rr)
                canvas.drawArc(oval, aEnd, aStart - aEnd, false, line)
            }
        }

        val tw = (2f * Math.toRadians(span.toDouble()).toFloat() * r) / n - dp(1.3f) // width of a dash at the outer edge
        for (k in 0 until n) {
            val slot = w.slots[k]
            val h = barH * (if (!s.heightCoding) 1f else when (slot.role) { DialModel.Role.RED -> 1f; DialModel.Role.AMBER -> 0.78f; else -> 0.5f })
            val angle = 90f + span - (k + 0.5f) * step
            canvas.save()
            canvas.rotate(angle, cx, cy)
            box.set(cx + r - h, cy - tw / 2f, cx + r, cy + tw / 2f)
            drawSlot(canvas, slot, minOf(tw / 2f, dp(2.5f)))
            canvas.restore()
        }

        // midnight: a blue line across the ribbon and the word "tomorrow" after it
        if (w.midnight in 0 until n) {
            val a = 90f + span - w.midnight * step
            line.strokeWidth = dp(1.5f)
            line.color = Palette.TOMORROW
            canvas.drawLine(px(cx, r - barH - dp(5f), a), py(cy, r - barH - dp(5f), a), px(cx, r + dp(3f), a), py(cy, r + dp(3f), a), line)
            text.textSize = sp(11f)
            text.color = if (known) Palette.TOMORROW_LIGHT else Palette.LABEL
            text.isFakeBoldText = true
            val la = a - 8f
            canvas.drawText(if (known) tomorrow else "$tomorrow?", px(cx, r - barH - dp(32f), la), py(cy, r - barH - dp(32f), la) + sp(11f) * 0.35f, text)
            text.isFakeBoldText = false
        }

        // the hours, inside, at the places where the hour really is
        text.textSize = sp(s.labelSp)
        val ticks = DayLine.hourTicks(w.start, n, 3)
        for ((k, hour) in ticks) {
            if (k < 2 || k > n - 2) continue
            val a = 90f + span - k * step
            text.color = if (hour == 0) Palette.TOMORROW_LIGHT else Palette.LABEL
            text.isFakeBoldText = hour == 0
            canvas.drawText("%02d".format(hour), px(cx, r - barH - dp(14f), a), py(cy, r - barH - dp(14f), a) + sp(s.labelSp) * 0.35f, text)
        }
        text.isFakeBoldText = false

        // now
        val an = 90f + span - w.nowPos * step
        line.strokeWidth = dp(2.6f)
        line.strokeCap = Paint.Cap.ROUND
        line.color = Palette.WHITE
        canvas.drawLine(px(cx, r - barH - dp(8f), an), py(cy, r - barH - dp(8f), an), px(cx, r + dp(4f), an), py(cy, r + dp(4f), an), line)
        line.strokeCap = Paint.Cap.BUTT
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

    private fun drawSlot(canvas: Canvas, slot: Ribbon.Slot, radius: Float) {
        when (slot.kind) {
            Ribbon.Kind.PAST -> { fill.color = dim(slot.role); fill.style = Paint.Style.FILL; canvas.drawRoundRect(box, radius, radius, fill) }
            Ribbon.Kind.TODAY -> { fill.color = main(slot.role); fill.style = Paint.Style.FILL; canvas.drawRoundRect(box, radius, radius, fill) }
            Ribbon.Kind.TOMORROW -> {
                fill.style = Paint.Style.FILL
                fill.color = (main(slot.role) and 0x00FFFFFF) or (46 shl 24)
                canvas.drawRoundRect(box, radius, radius, fill)
                line.strokeWidth = dp(1f)
                line.color = main(slot.role)
                canvas.drawRoundRect(box, radius, radius, line)
            }
            Ribbon.Kind.UNKNOWN -> {
                line.strokeWidth = dp(1f)
                line.color = Palette.NODATA
                canvas.drawRoundRect(box, radius, radius, line)
            }
        }
    }
}

/** The arc ribbon as a view: as wide as its parent, as tall as the arc needs. */
@SuppressLint("ViewConstructor") // only ever created from code, with its data
class ArcRibbonView(c: Context, private var data: RibbonData, private val style: ArcRibbonStyle) : View(c) {
    private val painter = ArcRibbonPainter(c)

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
        val w = MeasureSpec.getSize(widthMeasureSpec).toFloat()
        setMeasuredDimension(resolveSize(suggestedMinimumWidth, widthMeasureSpec), painter.height(w, data.window.slots.size, style).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        painter.draw(canvas, data.window, w / 2f, painter.centerY(w, data.window.slots.size, style), painter.radius(w), style)
    }
}
