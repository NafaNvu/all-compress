package nafa.nekolabs.compressbkp

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Komponen tampilan kecil, tanpa library tambahan. */
object Ui {
    val background = Color.parseColor("#0F1020")
    val card = Color.parseColor("#1A1C33")
    val chip = Color.parseColor("#272A48")
    val accent = Color.parseColor("#7C6CFF")
    val accent2 = Color.parseColor("#C05CF0")
    val text = Color.parseColor("#F2F2FA")
    val muted = Color.parseColor("#9A9CB8")
    val success = Color.parseColor("#4ADE9A")
    val error = Color.parseColor("#FF7A85")

    fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    fun Context.round(color: Int, radius: Int = 16) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun Context.gradient(radius: Int = 16) =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(accent, accent2)).apply {
            cornerRadius = dp(radius).toFloat()
        }

    fun View.clickableBackground(shape: GradientDrawable) {
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, null)
        isClickable = true
    }

    fun Context.label(value: String, size: Float = 14f, color: Int = Ui.text, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    fun Context.button(value: String, shape: GradientDrawable, onClick: () -> Unit) =
        label(value, 15f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(13), dp(16), dp(13))
            clickableBackground(shape)
            setOnClickListener { onClick() }
        }

    fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    fun Context.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

    /** Deretan pilihan berbentuk chip. */
    fun Context.chips(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val row = row()
        fun paint(active: Int) {
            for (i in 0 until row.childCount) {
                row.getChildAt(i).clickableBackground(if (i == active) gradient(12) else round(chip, 12))
            }
        }
        options.forEachIndexed { index, name ->
            val view = label(name, 13f).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(9), 0, dp(9))
                setOnClickListener { paint(index); onSelect(index) }
            }
            row.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        paint(selected)
        return row
    }
}
