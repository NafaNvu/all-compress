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
    var dark = false
        private set

    private fun pick(light: String, night: String) = Color.parseColor(if (dark) night else light)

    val background get() = pick("#F4F6FB", "#0D1220")
    val card get() = pick("#FFFFFF", "#171E31")
    val chip get() = pick("#E8ECF6", "#242D45")
    val accent get() = pick("#172B60", "#9DB4FF")
    val accent2 get() = pick("#2A4A99", "#8FA8F5")
    val text get() = pick("#141B33", "#EEF1FA")
    val muted get() = pick("#68708F", "#98A2C0")
    val success get() = pick("#0F7B52", "#4ADE9A")
    val error get() = pick("#C0364A", "#FF7A85")
    val onAccent = Color.WHITE
    private val fill = Color.parseColor("#172B60")
    private val fill2 = Color.parseColor("#3A5CB8")

    /** 0 = ikut sistem, 1 = terang, 2 = gelap. Panggil sebelum membuat tampilan. */
    fun load(context: Context) {
        Prefs.init(context)
        val night = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        dark = when (Prefs.int("theme")) {
            1 -> false
            2 -> true
            else -> night
        }
    }

    val theme get() = if (dark) android.R.style.Theme_Material_NoActionBar
    else android.R.style.Theme_Material_Light_NoActionBar

    fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    fun Context.round(color: Int, radius: Int = 16) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun Context.gradient(radius: Int = 16) =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(fill, fill2)).apply {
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
        label(value, 15f, if (shape.color == null || shape.color?.defaultColor == fill) onAccent else Ui.text, true).apply {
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

    /** Warnai status bar dan navigation bar sesuai tema. */
    @Suppress("DEPRECATION")
    fun android.view.Window.lightBars() {
        statusBarColor = background
        navigationBarColor = card
        decorView.systemUiVisibility = if (dark) 0
        else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
}
