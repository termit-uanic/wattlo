package app.wattlo.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import app.wattlo.Ribbon
import app.wattlo.RibbonPainter
import app.wattlo.RibbonStyle
import kotlin.math.ceil

/**
 * The ribbon for the widgets: drawn into a bitmap as wide as the widget (in pixels at this screen's density), so that the
 * ImageView shows it at its natural size and the dashes keep their proportions.
 */
object RibbonBitmap {
    fun render(c: Context, w: Ribbon.Window, widthDp: Float, style: RibbonStyle): Bitmap {
        val painter = RibbonPainter(c)
        val width = (widthDp * c.resources.displayMetrics.density).toInt().coerceIn(240, 1800)
        val bmp = Bitmap.createBitmap(width, ceil(painter.height(style)).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        painter.draw(Canvas(bmp), w, 0f, 0f, width.toFloat(), style)
        return bmp
    }
}

/** The radar ring for the 2x2 widget: a square bitmap, the ring as large as it allows. */
object RadarBitmap {
    fun render(c: Context, w: Ribbon.Window, sizeDp: Float): Bitmap {
        val d = c.resources.displayMetrics.density
        val size = (sizeDp * d).toInt().coerceIn(160, 900)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        app.wattlo.RadarPainter(c).draw(Canvas(bmp), w, size / 2f, size / 2f, size / 2f - 5f * d, 8f, labels = false)
        return bmp
    }
}

/** The ring of the 1x1 period widget: a dim track and over it the arc of what is left of the phase, from 12 o'clock. */
object PeriodRingBitmap {
    fun render(c: Context, fraction: Float, color: Int, sizeDp: Float): Bitmap {
        val d = c.resources.displayMetrics.density
        val size = (sizeDp * d).toInt().coerceIn(120, 720)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val stroke = size * 0.075f
        val box = android.graphics.RectF(stroke / 2, stroke / 2, size - stroke / 2, size - stroke / 2)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
        paint.color = 0xFF2A2D33.toInt()
        cv.drawArc(box, -90f, 360f, false, paint)
        if (fraction > 0.004f) {
            paint.color = color
            cv.drawArc(box, -90f, 360f * fraction.coerceAtMost(1f), false, paint)
        }
        return bmp
    }
}
