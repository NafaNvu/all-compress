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
        fun flag(text: String, on: Boolean, vararg keys: String) =
            list.addView(toggleRow(text, on) { value -> keys.forEach { Prefs.put(it, value) } })

        title("Tampilan")
        list.addView(choiceChips(listOf("0" to "Ikuti HP", "1" to "Terang", "2" to "Gelap"), Prefs.int("theme").toString()) {
            if (it.toInt() != Prefs.int("theme")) {
                Prefs.put("theme", it.toInt())
                dialog.dismiss()
                changedTheme()
            }
        })

        title("File hasil")
        val folder = Prefs.text("output")
        val shown = if (folder.isEmpty()) "Folder AllCompress (bawaan)" else Uri.decode(folder.substringAfterLast('/'))
        list.addView(card("Simpan ke", shown) {
            val sheet = Sheet(this, "Simpan hasil ke")
            sheet.option("Folder bawaan", "Movies, Pictures, Music / AllCompress", folder.isEmpty()) {
                Prefs.put("output", "")
                build()
            }
            sheet.option("Pilih folder lain", "", folder.isNotEmpty()) {
                dialog.dismiss()
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_OUTPUT_FOLDER)
            }
            sheet.show()
        })
        val template = Prefs.text("template").ifEmpty { "{name}_compressed" }
        list.addView(card("Nama file hasil", template) {
            val sheet = Sheet(this, "Nama file hasil", "{name} = nama asli · {n} = nomor urut · {date} = tanggal")
            val field = sheet.input("{name}_compressed", template, false)
            sheet.primary("Simpan") {
                Prefs.put("template", field.text.toString().trim())
                build()
            }
            sheet.show()
        })
        flag("Lewati yang sudah pernah dikompres", Prefs.flag("skip"), "skip")

        title("Saat memproses")
        list.addView(toggleRow("Mode hemat (HP tidak berat, lebih lama)", Prefs.flag("powersave")) {
            Prefs.put("powersave", it)
            Prefs.put("lowram", it)
            Prefs.put("lowpriority", it)
            Prefs.put("threads", 0)
        })
        flag("Percepat pakai chip HP", Prefs.flag("hwdec"), "hwdec")
        flag("Jeda kalau HP panas / baterai lemah", Prefs.flag("thermal", true), "thermal", "battery")
        list.addView(card("Tetap jalan saat aplikasi ditutup", "Buka pengaturan baterai HP") {
            runCatching { startActivity(Intent(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        })
    }

    build()
    dialog.setContentView(root)
    dialog.window?.lightBars()
    dialog.show()
}
