package app.wattlo.phone

import androidx.core.graphics.createBitmap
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
 * With `--es export previews` it draws every widget into files/previews/<name>_<w>x<h>.png (transparent corners):
 * store/render_widget_previews.py turns them into the widget pictures of the launcher's list (previewImage).
 */
class WidgetPreviewActivity : Activity() {
    @android.annotation.SuppressLint("SetTextI18n") // the parts are localized strings, numbers and separators
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        if (intent.getStringExtra("export") == "previews") { exportPreviews(d); return }
        intent.getStringExtra("sizes")?.let { sizesPage(it, d); return }
        if (intent.hasExtra("bar")) { barPage(d); return }
        intent.getStringExtra("page")?.takeIf { it.startsWith("store") }?.let { storePage(it, d); return }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((12 * d).toInt(), (24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt()) }
        val cases = listOf(
            Triple(BarsWidget::class.java, 350, 140), Triple(BarsWidget::class.java, 350, 235),
            Triple(RibbonStripWidget::class.java, 350, 105), Triple(RibbonStripWidget::class.java, 350, 77), Triple(HorizonWidget::class.java, 350, 340),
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

    /**
     * Every widget at the sizes a launcher gives it, measured on the devices: `--es sizes hyperos` (alias `xiaomi`) is HyperOS on
     * a Xiaomi 14 Ultra at 1080x2400, 420 dpi (a 1x1 widget is only 61 x 79 dp, the gaps between widgets are 36 dp across and
     * 17 dp down), `--es sizes pixel` the Pixel launcher (82 x 105 dp). The `part` extra (0..3) picks a group: 3 is the 1x1 row.
     */
    @android.annotation.SuppressLint("SetTextI18n") // the parts are localized strings, numbers and separators
    private fun sizesPage(kind: String, d: Float) {
        val (tw, th, gx, gy) = if (kind == "xiaomi" || kind == "hyperos") listOf(61, 79, 36, 17) else listOf(82, 105, 7, 12)
        fun h(rows: Int) = rows * th + (rows - 1) * gy
        val w4 = 4 * tw + 3 * gx
        val w2 = 2 * tw + gx
        val all = listOf(
            Triple(SmallWidget::class.java, w2, h(1)), Triple(SmallWidget::class.java, w4, h(1)), Triple(RibbonStripWidget::class.java, w4, h(1)),
            Triple(RadarWidget::class.java, w2, h(2)), Triple(MediumWidget::class.java, w4, h(2)), Triple(BarsWidget::class.java, w4, h(2)),
            Triple(TodayWidget::class.java, w4, h(4)), Triple(LargeWidget::class.java, w4, h(4)),
            Triple(EventsWidget::class.java, w4, h(4)), Triple(HorizonWidget::class.java, w4, h(4)),
        )
        val part = intent.getIntExtra("part", 0)
        // `--ei at <minute of the day>`: draw the widgets as if it were that time today
        val now = intent.getIntExtra("at", -1).takeIf { it >= 0 }?.let {
            java.time.ZonedDateTime.now(app.wattlo.Schedule.ZONE).toLocalDate().atStartOfDay(app.wattlo.Schedule.ZONE).plusMinutes(it.toLong())
        } ?: java.time.ZonedDateTime.now(app.wattlo.Schedule.ZONE)
        if (part == 3) { unitsRow(d, tw, th, gx, now); return }
        val cases = when (part) { 0 -> all.subList(0, 6); 1 -> all.subList(6, 8); 2 -> all.subList(8, 10); else -> all }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((10 * d).toInt(), (20 * d).toInt(), (10 * d).toInt(), (10 * d).toInt()) }
        for ((provider, w, hh) in cases) {
            column.addView(TextView(this).apply { text = "${provider.simpleName} ${w}x$hh"; setTextColor(0xFF9AA0AA.toInt()); textSize = 10f })
            val frame = FrameLayout(this)
            Widgets.preview(this, provider, w, hh, now).apply(this, frame)?.let { frame.addView(it) }
            column.addView(frame, LinearLayout.LayoutParams((w * d).toInt(), (hh * d).toInt()).apply { bottomMargin = (8 * d).toInt() })
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF0F1722.toInt()); addView(column, MATCH_PARENT, WRAP_CONTENT) })
    }

    /**
     * The widgets as the launcher's list shows them: one cell is 76 dp wide and high, with 8 dp between the cells.
     * Keep this list in step with the widgets of the manifest: every one needs a picture (android:previewImage).
     */
    private fun exportPreviews(d: Float) {
        fun cells(n: Int) = n * 76 + (n - 1) * 8
        val specs = listOf(
            Triple("countdown", CountdownWidget::class.java, cells(1) to cells(1)), Triple("next", NextWidget::class.java, cells(1) to cells(1)),
            Triple("period", PeriodWidget::class.java, cells(1) to cells(1)), Triple("change", ChangeTimeWidget::class.java, cells(1) to cells(1)),
            Triple("small", SmallWidget::class.java, cells(2) to cells(1)), Triple("radar", RadarWidget::class.java, cells(2) to cells(2)),
            Triple("ribbon_strip", RibbonStripWidget::class.java, cells(4) to cells(1)),
            Triple("medium", MediumWidget::class.java, cells(4) to cells(2)), Triple("bars", BarsWidget::class.java, cells(4) to cells(2)),
            Triple("large", LargeWidget::class.java, cells(4) to cells(4)), Triple("today", TodayWidget::class.java, cells(4) to cells(4)),
            Triple("events", EventsWidget::class.java, cells(4) to cells(4)), Triple("horizon", HorizonWidget::class.java, cells(4) to cells(4)),
        )
        val dir = java.io.File(filesDir, "previews").apply { deleteRecursively(); mkdirs() }
        val drawn = mutableListOf<Pair<java.io.File, android.graphics.Bitmap>>() // drawn here, written on a worker thread
        for ((name, provider, size) in specs) {
            val (w, h) = size
            val pw = (w * d).toInt()
            val ph = (h * d).toInt()
            val frame = FrameLayout(this)
            Widgets.preview(this, provider, w, h).apply(this, frame)?.let { frame.addView(it) }
            frame.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(pw, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(ph, android.view.View.MeasureSpec.EXACTLY)
            )
            frame.layout(0, 0, pw, ph)
            val bmp = createBitmap(pw, ph)
            frame.draw(android.graphics.Canvas(bmp))
            drawn += java.io.File(dir, "${name}_${w}x$h.png") to bmp
        }
        kotlin.concurrent.thread {
            for ((file, bmp) in drawn) file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            java.io.File(dir, "done").writeText("ok")
            runOnUiThread { finish() }
        }
    }

    /** The four 1x1 widgets side by side, [w1] x [cell] dp each, [gap] dp apart. */
    private fun unitsRow(d: Float, w1: Int, cell: Int, gap: Int, now: java.time.ZonedDateTime) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (provider in listOf(CountdownWidget::class.java, NextWidget::class.java, PeriodWidget::class.java, ChangeTimeWidget::class.java)) {
            val frame = FrameLayout(this)
            Widgets.preview(this, provider, w1, cell, now).apply(this, frame)?.let { frame.addView(it) }
            row.addView(frame, LinearLayout.LayoutParams((w1 * d).toInt(), (cell * d).toInt()).apply { rightMargin = (gap * d).toInt() })
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((10 * d).toInt(), (40 * d).toInt(), (10 * d).toInt(), 0) }
        column.addView(row)
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF0F1722.toInt()); addView(column, MATCH_PARENT, WRAP_CONTENT) })
    }

    /** The bar of tomorrow (Today widget) on a made-up day, since the debug data has no tomorrow. */
    private fun barPage(d: Float) {
        val flags = BooleanArray(app.wattlo.Schedule.SLOTS) { it in 4..6 || it in 16..22 || it in 36..40 }
        val maybe = BooleanArray(app.wattlo.Schedule.SLOTS) { it in 7..8 || it in 23..23 }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((10 * d).toInt(), (40 * d).toInt(), (10 * d).toInt(), 0) }
        for ((label, cur) in listOf("tomorrow (nothing over)" to -1, "today (the morning is over)" to 20)) {
            column.addView(TextView(this).apply { text = label; setTextColor(0xFF9AA0AA.toInt()); textSize = 12f })
            val img = android.widget.ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_XY
                setImageBitmap(WidgetBar.render(flags, maybe, cur, if (cur < 0) -1 else cur * 30, true, false))
            }
            column.addView(img, LinearLayout.LayoutParams((340 * d).toInt(), (19 * d).toInt()).apply { bottomMargin = (16 * d).toInt() })
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF1A1D22.toInt()); addView(column, MATCH_PARENT, WRAP_CONTENT) })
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
