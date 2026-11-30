package app.wattlo.phone

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Debug builds only: the widgets at a few sizes, drawn the way the launcher gets them.
 * With `--es page store1` / `store2` it shows the widgets the way a home screen would, without captions: the store
 * screenshots (store/screenshots.py) are made of these pages.
 */
class WidgetPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        intent.getStringExtra("page")?.takeIf { it.startsWith("store") }?.let { storePage(it, d); return }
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

    /** Widgets on a wallpaper-like background, laid out like on a home screen of a 360 dp wide phone. */
    private fun storePage(page: String, d: Float) {
        fun add(parent: LinearLayout, provider: Class<*>, w: Int, h: Int, bottom: Int = 12) {
            val frame = FrameLayout(this)
            Widgets.preview(this, provider, w, h).apply(this, frame)?.let { frame.addView(it) }
            parent.addView(frame, LinearLayout.LayoutParams((w * d).toInt(), (h * d).toInt()).apply { bottomMargin = (bottom * d).toInt() })
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((10 * d).toInt(), (56 * d).toInt(), (10 * d).toInt(), 0)
        }
        if (page == "store1") {
            add(column, BarsWidget::class.java, 340, 235)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            add(row, RadarWidget::class.java, 166, 166, 0)
            val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            add(right, SmallWidget::class.java, 166, 166, 0)
            row.addView(right, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = (8 * d).toInt() })
            column.addView(row)
            add(column, RibbonStripWidget::class.java, 340, 105, 0)
        } else {
            add(column, HorizonWidget::class.java, 340, 380)
            add(column, BarsWidget::class.java, 340, 140)
            add(column, SmallWidget::class.java, 340, 105, 0)
        }
        setContentView(FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1C2B4A.toInt(), 0xFF2B1F3D.toInt(), 0xFF0F1722.toInt())
            )
            // centred: on a tablet the column of widgets stays as wide as on a phone
            addView(column, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, android.view.Gravity.CENTER_HORIZONTAL))
        })
    }
}
