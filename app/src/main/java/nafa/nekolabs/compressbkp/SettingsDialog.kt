package nafa.nekolabs.compressbkp

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
import android.widget.LinearLayout
import android.widget.ScrollView
import nafa.nekolabs.compressbkp.Ui.button
import nafa.nekolabs.compressbkp.Ui.column
import nafa.nekolabs.compressbkp.Ui.dp
import nafa.nekolabs.compressbkp.Ui.gradient
import nafa.nekolabs.compressbkp.Ui.label
import nafa.nekolabs.compressbkp.Ui.lightBars
import nafa.nekolabs.compressbkp.Ui.round
import nafa.nekolabs.compressbkp.Ui.row

const val REQUEST_OUTPUT_FOLDER = 3

/** Layar pengaturan aplikasi. `changedTheme` dipanggil kalau tema diganti. */
fun Activity.showSettings(changedTheme: () -> Unit) {
    val dialog = Dialog(this, Ui.theme)
    val root = column().apply { setBackgroundColor(Ui.background); fitsSystemWindows = true }
    val bar = row().apply { setPadding(dp(16), dp(14), dp(16), dp(8)) }
    bar.addView(label("Pengaturan", 22f, Ui.accent, true), LinearLayout.LayoutParams(0, -2, 1f))
    bar.addView(button("Selesai", gradient(12)) { dialog.dismiss() })
    root.addView(bar)
    val list = column().apply { setPadding(dp(16), 0, dp(16), dp(32)) }
    root.addView(ScrollView(this).apply { addView(list) })

    fun build() {
        list.removeAllViews()
        fun title(text: String) = list.addView(label(text, 14f, Ui.accent, true).apply { setPadding(0, dp(18), 0, dp(4)) })
        fun flag(text: String, key: String, fallback: Boolean = false) =
            list.addView(toggleRow(text, Prefs.flag(key, fallback)) { Prefs.put(key, it) })

        title("Tampilan")
        list.addView(picker(
            "Tema", listOf("0" to "Ikuti sistem", "1" to "Terang", "2" to "Gelap"), Prefs.int("theme").toString(),
        ) {
            Prefs.put("theme", it.toInt())
            dialog.dismiss()
            changedTheme()
        })

        title("File hasil")
        val folder = Prefs.text("output")
        val shown = if (folder.isEmpty()) "Movies, Pictures, Music / AllCompress"
        else Uri.decode(folder.substringAfterLast('/'))
        list.addView(button("Folder hasil: $shown", round(Ui.card)) {
            dialog.dismiss()
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_OUTPUT_FOLDER)
        })
        if (folder.isNotEmpty()) {
            list.addView(button("Pakai folder bawaan", round(Ui.chip)) { Prefs.put("output", ""); build() })
        }
        list.addView(inputRow("Nama file", Prefs.text("template").ifEmpty { "{name}_compressed" }, false) {
            Prefs.put("template", it)
            build()
        })
        list.addView(label("{name} nama asli · {n} nomor urut · {date} tanggal", 12f, Ui.muted))
        flag("Lewati kalau hasil sudah ada", "skip")

        title("Performa")
        list.addView(picker(
            "Batas thread CPU", listOf("0" to "Otomatis", "1" to "1", "2" to "2", "4" to "4", "6" to "6", "8" to "8"),
            Prefs.int("threads").toString(),
        ) { Prefs.put("threads", it.toInt()); build() })
        flag("Hemat RAM", "lowram")
        flag("Decode video pakai hardware", "hwdec")
        flag("Mode hemat daya (2 thread, preset cepat)", "powersave")
        flag("Prioritas proses rendah", "lowpriority")

        title("Keandalan")
        flag("Jeda kalau HP terlalu panas", "thermal", true)
        flag("Jeda kalau baterai 15% atau kurang", "battery")
        flag("Coba ulang sekali kalau gagal", "retry", true)
        list.addView(button("Izinkan jalan di latar belakang", round(Ui.card)) {
            runCatching { startActivity(Intent(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        })
    }

    build()
    dialog.setContentView(root)
    dialog.window?.lightBars()
    dialog.show()
}
