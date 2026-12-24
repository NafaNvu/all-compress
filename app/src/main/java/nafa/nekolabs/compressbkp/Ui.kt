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
    val background = Color.parseColor("#F4F6FB")
    val card = Color.WHITE
    val chip = Color.parseColor("#E8ECF6")
    val accent = Color.parseColor("#172B60")
    val accent2 = Color.parseColor("#2A4A99")
    val text = Color.parseColor("#141B33")
    val muted = Color.parseColor("#68708F")
    val success = Color.parseColor("#0F7B52")
    val error = Color.parseColor("#C0364A")
    val onAccent = Color.WHITE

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
        background = RippleDrawable(ColorStateList.valueOf(0x33808AB0), shape, null)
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
        label(value, 15f, if (shape.color == null || shape.color?.defaultColor == accent) onAccent else Ui.text, true).apply {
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
                val view = row.getChildAt(i) as TextView
                view.clickableBackground(if (i == active) gradient(12) else round(chip, 12))
                view.setTextColor(if (i == active) onAccent else Ui.text)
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

    /** Status bar terang dengan ikon gelap. */
    @Suppress("DEPRECATION")
    fun android.view.Window.lightBars() {
        statusBarColor = background
        navigationBarColor = card
        decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
}
