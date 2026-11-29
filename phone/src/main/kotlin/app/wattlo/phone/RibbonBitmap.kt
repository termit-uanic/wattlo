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
