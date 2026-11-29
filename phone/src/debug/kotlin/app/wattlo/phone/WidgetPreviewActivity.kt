package app.wattlo.phone

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Debug builds only: the widgets at a few sizes, drawn the way the launcher gets them. */
class WidgetPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((12 * d).toInt(), (24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt()) }
        val cases = listOf(
            Triple(BarsWidget::class.java, 350, 140), Triple(BarsWidget::class.java, 350, 235),
            Triple(RibbonStripWidget::class.java, 350, 105), Triple(HorizonWidget::class.java, 350, 340),
            Triple(SmallWidget::class.java, 170, 105), Triple(SmallWidget::class.java, 350, 105),
            Triple(RadarWidget::class.java, 170, 170),
        )
        for ((provider, w, h) in cases) {
            column.addView(TextView(this).apply { text = "${provider.simpleName} ${w}x$h"; setTextColor(0xFF9AA0AA.toInt()); textSize = 12f })
            val frame = FrameLayout(this)
            Widgets.preview(this, provider, w, h).apply(this, frame)?.let { frame.addView(it) }
            column.addView(frame, LinearLayout.LayoutParams((w * d).toInt(), (h * d).toInt()).apply { bottomMargin = (14 * d).toInt() })
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF0F1722.toInt()); addView(column, MATCH_PARENT, WRAP_CONTENT) })
    }
}
