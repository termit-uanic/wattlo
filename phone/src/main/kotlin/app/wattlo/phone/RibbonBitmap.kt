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
