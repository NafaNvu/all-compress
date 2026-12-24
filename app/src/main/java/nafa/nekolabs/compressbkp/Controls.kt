package nafa.nekolabs.compressbkp

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import nafa.nekolabs.compressbkp.Ui.clickableBackground
import nafa.nekolabs.compressbkp.Ui.column
import nafa.nekolabs.compressbkp.Ui.dp
import nafa.nekolabs.compressbkp.Ui.label
import nafa.nekolabs.compressbkp.Ui.round

private fun View.spaced() = apply {
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) }
}

private fun Activity.line(text: String, onClick: () -> Unit): TextView = label(text, 14f).apply {
    setPadding(dp(14), dp(13), dp(14), dp(13))
    clickableBackground(round(Ui.card, 12))
    setOnClickListener { onClick() }
}

/** Pilihan tunggal: tombol yang membuka daftar. `choices` = nilai ke nama. */
fun Activity.picker(title: String, choices: List<Pair<String, String>>, current: String, done: (String) -> Unit): View {
    val index = choices.indexOfFirst { it.first == current }.coerceAtLeast(0)
    return line("$title:  ${choices[index].second}  ▾") {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(choices.map { it.second }.toTypedArray(), index) { dialog, which ->
                dialog.dismiss()
                done(choices[which].first)
            }.show()
    }.spaced()
}

fun Activity.toggleRow(title: String, on: Boolean, done: (Boolean) -> Unit): View = Switch(this).apply {
    text = title
    textSize = 14f
    setTextColor(Ui.text)
    isChecked = on
    setPadding(dp(14), dp(10), dp(14), dp(10))
    background = round(Ui.card, 12)
    setOnCheckedChangeListener { _, value -> done(value) }
}.spaced()

fun Activity.inputRow(title: String, current: String, numeric: Boolean, done: (String) -> Unit): View =
    line("$title:  ${current.ifEmpty { "—" }}  ✎") {
        val field = EditText(this).apply {
            setText(current)
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        AlertDialog.Builder(this).setTitle(title).setView(field)
            .setPositiveButton("Simpan") { _, _ -> done(field.text.toString().trim()) }
            .setNeutralButton("Kosongkan") { _, _ -> done("") }
            .setNegativeButton("Batal", null)
            .show()
    }.spaced()

val IMAGE_FORMATS = listOf(
    "10" to "Otomatis", "0" to "JPEG", "3" to "PNG", "1" to "WebP", "2" to "AVIF", "4" to "JPEG XL (JXL)",
    "5" to "HEIC", "9" to "HEIF", "7" to "GIF", "6" to "TIFF", "8" to "BMP",
)

private fun choices(vararg pairs: String) = pairs.map {
    val (value, name) = it.split('=', limit = 2)
    value to name
}

/** Bagian lanjutan di layar pengaturan; dibuka-tutup per judul. */
private val openSections = mutableSetOf<String>()

fun addSections(activity: Activity, parent: LinearLayout, video: Boolean, settings: Settings, apply: (Settings) -> Unit) {
    with(activity) {
        fun section(title: String, fill: LinearLayout.() -> Unit) {
            val body = column()
            body.fill()
            body.visibility = if (title in openSections) View.VISIBLE else View.GONE
            val head = label("$title  ▾", 14f, Ui.accent, true).apply { setPadding(0, dp(18), 0, dp(6)) }
            head.setOnClickListener {
                val show = body.visibility != View.VISIBLE
                body.visibility = if (show) View.VISIBLE else View.GONE
                if (show) openSections.add(title) else openSections.remove(title)
            }
            parent.addView(head)
            parent.addView(body)
        }

        fun LinearLayout.pick(title: String, key: String, list: List<Pair<String, String>>) =
            addView(picker(title, list, settings.get(key)) { apply(settings.with(key, it)) })
        fun LinearLayout.flag(title: String, key: String) =
            addView(toggleRow(title, settings.get(key) == "1") { apply(settings.with(key, if (it) "1" else "")) })
        fun LinearLayout.input(title: String, key: String, numeric: Boolean = true) =
            addView(inputRow(title, settings.get(key), numeric) { value ->
                // ';' dan '=' dipakai sebagai pemisah opsi
                apply(settings.with(key, value.replace(";", "").replace("=", "")))
            })

        if (video) {
            section("Codec & mode kompresi") {
                pick("Codec video", "vcodec", choices(
                    "=H.264", "h265=H.265 / HEVC", "av1=AV1 (lambat)", "vp8=VP8", "vp9=VP9", "mpeg4=MPEG-4",
                    "mpeg2=MPEG-2", "prores=ProRes", "dnxhd=DNxHR", "copy=Salin stream (tanpa encode)",
                ))
                pick("Mode", "rc", choices(
                    "=Kualitas konstan (CRF)", "cbr=Bitrate konstan (CBR)", "abr=Bitrate rata-rata (ABR)",
                    "size=Target ukuran file",
                ))
                if (settings.get("rc") == "cbr" || settings.get("rc") == "abr") input("Bitrate video (kbps)", "kbps")
                if (settings.get("rc") == "size") input("Target ukuran (MB)", "mb")
                pick("Kecepatan encode", "speed", choices("=Seimbang", "cepat=Cepat", "lambat=Lebih kecil (lambat)"))
                pick("Frame rate", "fps", choices("=Asli", "60=60 fps", "30=30 fps", "24=24 fps", "15=15 fps"))
                flag("Two-pass (ukuran lebih akurat)", "twopass")
                flag("Lossless (H.264/H.265/VP9/AV1)", "lossless")
                flag("Encoder hardware (H.264/H.265)", "hw")
            }
            section("Potong & ubah video") {
                input("Mulai dari (detik)", "ss")
                input("Berhenti di (detik)", "to")
                pick("Crop tengah", "crop", choices("=Tidak", "16:9=16:9", "4:3=4:3", "1:1=1:1", "9:16=9:16", "3:2=3:2"))
                pick("Putar", "rot", choices("=Tidak", "90=90°", "180=180°", "270=270°"))
                flag("Balik horizontal", "hflip")
                flag("Balik vertikal", "vflip")
                flag("Stabilisasi (deshake)", "stab")
            }
            section("Audio") {
                pick("Codec audio", "acodec", choices(
                    "=Otomatis", "aac=AAC", "mp3=MP3", "opus=Opus", "vorbis=Vorbis", "flac=FLAC", "alac=ALAC",
                    "pcm=WAV / PCM", "ac3=AC3", "eac3=E-AC3", "dts=DTS", "copy=Passthrough (salin)",
                ))
                pick("Bitrate audio", "ab", choices("=Otomatis", "64=64k", "96=96k", "128=128k", "192=192k", "256=256k", "320=320k"))
                pick("Sample rate", "ar", choices("=Asli", "22050=22,05 kHz", "44100=44,1 kHz", "48000=48 kHz"))
                pick("Channel", "ac", choices("=Asli", "1=Mono", "2=Stereo", "6=5.1"))
                pick("Volume", "vol", choices("=100%", "25=25%", "50=50%", "75=75%", "150=150%", "200=200%", "300=300%"))
                flag("Normalisasi volume", "norm")
                flag("Hapus audio (bisu)", "mute")
                flag("Ambil audionya saja", "extract")
            }
        } else {
            section("Mode & metadata") {
                flag("Lossless (PNG/WebP/AVIF/JXL/TIFF)", "lossless")
                flag("Hapus metadata (EXIF, lokasi)", "strip")
            }
            section("Potong & ubah foto") {
                pick("Crop tengah", "crop", choices("=Tidak", "16:9=16:9", "4:3=4:3", "1:1=1:1", "9:16=9:16", "3:2=3:2"))
                pick("Putar", "rot", choices("=Tidak", "90=90°", "180=180°", "270=270°"))
                flag("Balik horizontal", "hflip")
                flag("Balik vertikal", "vflip")
                flag("Hapus latar polos", "nobg")
                if (settings.get("nobg") == "1") {
                    pick("Toleransi warna latar", "tol", choices("=Rendah", "30=Sedang", "60=Tinggi"))
                }
            }
        }
        section("Warna, ketajaman, noise") {
            pick("Kecerahan", "bright", choices("=Normal", "-30=-30", "-15=-15", "15=+15", "30=+30"))
            pick("Kontras", "contrast", choices("=Normal", "75=75%", "115=115%", "130=130%", "150=150%"))
            pick("Saturasi", "sat", choices("=Normal", "0=Hitam putih", "70=70%", "125=125%", "150=150%"))
            pick("Pertajam", "sharp", choices("=Tidak", "1=Ringan", "2=Kuat"))
            pick("Kurangi noise", "denoise", choices("=Tidak", "1=Ringan", "2=Kuat"))
        }
        section("Watermark") {
            input("Teks watermark", "wmtext", numeric = false)
            pick("Posisi", "wmpos", choices("=Kanan bawah", "1=Kiri bawah", "2=Kanan atas", "3=Kiri atas", "4=Tengah"))
        }
        if (video) section("Metadata") { flag("Hapus metadata", "strip") }
    }
}
