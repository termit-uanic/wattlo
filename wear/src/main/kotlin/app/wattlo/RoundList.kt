package app.wattlo

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A single-choice list on the whole round screen (Wear OS quality: nothing is cut off by the screen
 * edges at any font size). The platform AlertDialog is a rectangle and loses its corners on a watch.
 * Rows stay inside the circle: the closer a row is to the top or the bottom, the smaller it is drawn.
 */
fun Activity.showRoundList(title: String, items: List<String>, checked: Int, onPick: (Int) -> Unit) {
    val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
    val screen = resources.displayMetrics.widthPixels
    fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        // The wide bottom padding lets the last row be scrolled up to where the screen is wide enough
        setPadding((screen * 0.09f).toInt(), (screen * 0.14f).toInt(), (screen * 0.09f).toInt(), (screen * 0.32f).toInt())
    }
    column.addView(TextView(this).apply {
        text = title
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(Palette.WHITE)
        setPadding(dp(12f), 0, dp(12f), dp(8f))
    })
    val rows = items.mapIndexed { i, item ->
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48f) // the minimum touch target
            setPadding(dp(14f), dp(6f), dp(6f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(22f).toFloat()
                setColor(Palette.CARD)
            }
            addView(TextView(this@showRoundList).apply {
                text = item
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(Palette.WHITE)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(RadioButton(this@showRoundList).apply {
                isChecked = i == checked
                isClickable = false
                isFocusable = false
                buttonTintList = android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Palette.AMBER, Palette.GREY),
                )
            })
            isSelected = i == checked
            setOnClickListener {
                dialog.dismiss()
                onPick(i)
            }
        }.also { row ->
            column.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4f) })
        }
    }
    val scroll = ScrollView(this).apply {
        isFocusable = true
        isFocusableInTouchMode = true // the rotating bezel scrolls the list
        background = ColorDrawable(Palette.BG)
        addView(column)
    }

    fun fitToCircle() {
        val r = scroll.height / 2f
        if (r <= 0f) return
        for (i in 0 until column.childCount) {
            val v = column.getChildAt(i)
            // The edge of the row that is farther from the middle of the screen decides how wide it may be
            val top = v.top - scroll.scrollY
            val far = maxOf(abs(top - r), abs(top + v.height - r)).coerceAtMost(r)
            val room = sqrt(r * r - far * far)
            val fit = room / (v.width / 2f)
            val scale = fit.coerceIn(MIN_SCALE, 1f)
            v.scaleX = scale
            v.scaleY = scale
            // A row that does not fit even when small fades out instead of showing cut-off text
            v.alpha = ((fit - HIDDEN_AT) / (FULL_AT - HIDDEN_AT)).coerceIn(0f, 1f)
        }
    }
    scroll.setOnScrollChangeListener { _: View, _, _, _, _ -> fitToCircle() }
    scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitToCircle() }

    dialog.setContentView(scroll)
    dialog.window?.setLayout(MATCH_PARENT, MATCH_PARENT)
    dialog.show()
    scroll.requestFocus()
    scroll.post {
        // Open with the current value in view; short lists stay at the top, so the title is never pushed off the screen
        val row = rows.getOrNull(checked)
        if (row != null && items.size > SHORT_LIST && row.bottom > scroll.height * 0.82f) {
            scroll.scrollTo(0, row.top + row.height / 2 - scroll.height / 2)
        }
        fitToCircle()
    }
}

private const val SHORT_LIST = 3
private const val MIN_SCALE = 0.6f
private const val HIDDEN_AT = 0.45f
private const val FULL_AT = 0.8f
