package nafa.nekolabs.compressbkp

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import nafa.nekolabs.compressbkp.Ui.button
import nafa.nekolabs.compressbkp.Ui.clickableBackground
import nafa.nekolabs.compressbkp.Ui.column
import nafa.nekolabs.compressbkp.Ui.dp
import nafa.nekolabs.compressbkp.Ui.gradient
import nafa.nekolabs.compressbkp.Ui.label
import nafa.nekolabs.compressbkp.Ui.round
import nafa.nekolabs.compressbkp.Ui.row

/** Deretan chip yang otomatis pindah baris. */
class Flow(context: Context) : ViewGroup(context) {
    private val gap = (8 * resources.displayMetrics.density).toInt()

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        var x = 0
        var y = 0
        var line = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            child.measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            if (x > 0 && x + child.measuredWidth > width) {
                x = 0
                y += line + gap
                line = 0
            }
            x += child.measuredWidth + gap
            line = maxOf(line, child.measuredHeight)
        }
        setMeasuredDimension(width, y + line)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var x = 0
        var y = 0
        var line = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (x > 0 && x + child.measuredWidth > r - l) {
                x = 0
                y += line + gap
                line = 0
            }
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            x += child.measuredWidth + gap
            line = maxOf(line, child.measuredHeight)
        }
    }
}

/** Chip pilihan; ketuk untuk memilih, sorotan pindah sendiri. */
fun Activity.choiceChips(choices: List<Pair<String, String>>, current: String, done: (String) -> Unit): View {
    val flow = Flow(this)
    fun paint(active: String) {
        for (i in 0 until flow.childCount) {
            val view = flow.getChildAt(i) as android.widget.TextView
            val on = view.tag == active
            view.clickableBackground(if (on) gradient(20) else round(Ui.chip, 20))
            view.setTextColor(if (on) Ui.onAccent else Ui.text)
        }
    }
    for ((value, name) in choices) {
        flow.addView(label(name, 14f).apply {
            tag = value
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener { paint(value); done(value) }
        })
    }
    paint(current)
    return flow
}

/** Kartu satu baris: judul, keterangan / nilai sekarang, dan panah. */
fun Activity.card(title: String, subtitle: String, selected: Boolean = false, onClick: () -> Unit): View {
    val box = row().apply {
        setPadding(dp(16), dp(13), dp(14), dp(13))
        val shape = round(if (selected) Ui.chip else Ui.card, 16)
        if (selected) shape.setStroke(dp(2), Ui.accent)
        clickableBackground(shape)
        setOnClickListener { onClick() }
    }
    val texts = column()
    texts.addView(label(title, 15f, bold = true))
    if (subtitle.isNotEmpty()) texts.addView(label(subtitle, 13f, Ui.muted).apply { setPadding(0, dp(2), 0, 0) })
    box.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
    box.addView(label(if (selected) "✓" else "›", 20f, Ui.accent, true).apply { setPadding(dp(10), 0, 0, 0) })
    box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    return box
}

/** Panel dari bawah layar, pengganti dialog bawaan Android. */
class Sheet(private val activity: Activity, title: String, subtitle: String = "") {
    private val dialog = Dialog(activity, Ui.theme)
    private val root = activity.column()
    val body = activity.column()

    init {
        with(activity) {
            root.background = GradientDrawable().apply {
                setColor(Ui.background)
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            root.setPadding(dp(20), dp(10), dp(20), dp(18))
            val handle = View(this).apply { background = round(Ui.chip, 4) }
            root.addView(handle, LinearLayout.LayoutParams(dp(44), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            root.addView(label(title, 20f, Ui.accent, true).apply { setPadding(0, dp(14), 0, 0) })
            if (subtitle.isNotEmpty()) root.addView(label(subtitle, 13f, Ui.muted).apply { setPadding(0, dp(4), 0, 0) })

            val limit = (resources.displayMetrics.heightPixels * 0.62).toInt()
            val scroll = object : ScrollView(this) {
                override fun onMeasure(widthSpec: Int, heightSpec: Int) = super.onMeasure(
                    widthSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST),
                )
            }
            body.setPadding(0, dp(8), 0, dp(4))
            scroll.addView(body)
            root.addView(scroll)
        }
    }

    fun heading(text: String) = with(activity) {
        body.addView(label(text, 14f, bold = true).apply { setPadding(0, dp(14), 0, dp(8)) })
    }

    fun note(text: String) = with(activity) {
        body.addView(label(text, 13f, Ui.muted).apply { setPadding(0, dp(10), 0, 0) })
    }

    fun option(title: String, subtitle: String = "", selected: Boolean = false, onClick: () -> Unit) {
        body.addView(activity.card(title, subtitle, selected) { dismiss(); onClick() })
    }

    fun chips(choices: List<Pair<String, String>>, current: String, done: (String) -> Unit) {
        body.addView(activity.choiceChips(choices, current, done))
    }

    fun toggle(title: String, on: Boolean, done: (Boolean) -> Unit) {
        body.addView(activity.toggleRow(title, on, done))
    }

    fun input(hint: String, current: String, numeric: Boolean): EditText = with(activity) {
        val field = EditText(this).apply {
            this.hint = hint
            setText(current)
            textSize = 17f
            setTextColor(Ui.text)
            setHintTextColor(Ui.muted)
            setSingleLine()
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            background = round(Ui.card, 14)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        body.addView(field, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        field
    }

    /** Tombol utama di bawah panel. */
    fun primary(text: String, onClick: () -> Unit) = with(activity) {
        root.addView(
            button(text, gradient()) { dismiss(); onClick() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) },
        )
    }

    fun dismiss() = dialog.dismiss()

    fun show() {
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(-1, -2)
            setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
    }
}

fun Activity.toggleRow(title: String, on: Boolean, done: (Boolean) -> Unit): View = Switch(this).apply {
    text = title
    textSize = 15f
    setTextColor(Ui.text)
    isChecked = on
    setPadding(dp(16), dp(13), dp(14), dp(13))
    background = round(Ui.card, 16)
    setOnCheckedChangeListener { _, value -> done(value) }
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
}
