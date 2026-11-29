package app.wattlo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import kotlin.math.cos
import kotlin.math.sin

/**
 * The radar ring on a canvas (the widgets): "now" is always at the top and the whole circle is the window of the ribbon,
 * so the ring has turned a little since the last picture. Past slots are dark, tomorrow is thinner and see-through inside a
 * tinted band, and a blue stroke marks midnight. With [labels] every third hour is written outside the dashes.
 */
class RadarPainter(c: Context) {
    private val dm = c.resources.displayMetrics
    private fun dp(v: Float) = v * dm.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, dm)

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val oval = RectF()

    /** [radius] is the outer edge of the dashes; [thickDp] the thickness of a dash. */
    fun draw(canvas: Canvas, w: Ribbon.Window, cx: Float, cy: Float, radius: Float, thickDp: Float, labels: Boolean) {
        val n = w.slots.size
        if (n == 0) return
        val dps = 360f / n
        val thick = dp(thickDp)
        val mid = radius - thick / 2f
        oval.set(cx - mid, cy - mid, cx + mid, cy + mid)
        fun deg(pos: Float) = (pos - w.nowPos) * dps - 90f // from 3 o'clock, as canvas arcs want it

        if (w.midnight in 0 until n) {
            val known = w.tomorrowKnown
            stroke.strokeWidth = thick + dp(6f)
            stroke.strokeCap = Paint.Cap.BUTT
            stroke.color = if (known) 0x2460A5FA else 0x10FFFFFF
            canvas.drawArc(oval, deg(w.midnight.toFloat()), (n - w.midnight) * dps, false, stroke)
        }
        stroke.strokeCap = Paint.Cap.ROUND
        for (k in 0 until n) {
            val slot = w.slots[k]
            val main = when (slot.role) { DialModel.Role.RED -> Palette.RED; DialModel.Role.AMBER -> Palette.AMBER; DialModel.Role.GREEN -> Palette.GREEN; DialModel.Role.NO_DATA -> Palette.NODATA }
            val dim = when (slot.role) { DialModel.Role.RED -> Palette.RED_DIM; DialModel.Role.AMBER -> Palette.AMBER_DIM; DialModel.Role.GREEN -> Palette.GREEN_DIM; DialModel.Role.NO_DATA -> Palette.NODATA_DIM }
            when (slot.kind) {
                Ribbon.Kind.PAST -> { stroke.color = dim; stroke.strokeWidth = thick * 0.38f } // a thin trace, the coming slots are thick
                Ribbon.Kind.TODAY -> { stroke.color = main; stroke.strokeWidth = thick }
                Ribbon.Kind.TOMORROW -> { stroke.color = (main and 0x00FFFFFF) or (0xB0 shl 24); stroke.strokeWidth = thick * 0.75f }
                Ribbon.Kind.UNKNOWN -> { stroke.color = 0xFF2D323A.toInt(); stroke.strokeWidth = thick * 0.6f }
            }
            // a round cap adds half the thickness at both ends, so the line itself is shorter than its slot
            val capDeg = Math.toDegrees((thick / 2f / mid).toDouble()).toFloat() // the caps of a full dash, so that all pills are as long
            val line = (dps * 0.8f - 2f * capDeg).coerceAtLeast(0.5f)
            canvas.drawArc(oval, deg(k + 0.5f) - line / 2f, line, false, stroke)
        }
        stroke.strokeCap = Paint.Cap.BUTT

        if (w.midnight in 1 until n) {
            val a = Math.toRadians(deg(w.midnight.toFloat()).toDouble())
            stroke.strokeWidth = dp(1.5f)
            stroke.color = Palette.TOMORROW
            canvas.drawLine(cx + (radius - thick - dp(3f)) * cos(a).toFloat(), cy + (radius - thick - dp(3f)) * sin(a).toFloat(),
                cx + (radius + dp(3f)) * cos(a).toFloat(), cy + (radius + dp(3f)) * sin(a).toFloat(), stroke)
        }

        if (labels) {
            text.textSize = sp(9f)
            for ((k, hour) in DayLine.hourTicks(w.start, n, 3)) {
                if (k < 1 || k > n - 1) continue
                val a = Math.toRadians(deg(k.toFloat()).toDouble())
                val r = radius + dp(8f)
                text.color = if (hour == 0) Palette.TOMORROW_LIGHT else Palette.LABEL
                canvas.drawText("%02d".format(hour), cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat() + sp(9f) * 0.35f, text)
            }
        }

        // now: a white stroke at the top, reaching a little inside
        stroke.strokeWidth = dp(2.6f)
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = Palette.WHITE
        canvas.drawLine(cx, cy - radius - dp(3f), cx, cy - radius + thick + dp(5f), stroke)
        stroke.strokeCap = Paint.Cap.BUTT
    }
}
