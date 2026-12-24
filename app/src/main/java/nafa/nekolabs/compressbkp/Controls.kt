package nafa.nekolabs.compressbkp

import android.app.Activity
import android.widget.LinearLayout

val IMAGE_FORMATS = listOf(
    "10" to "Otomatis", "0" to "JPEG", "3" to "PNG", "1" to "WebP", "2" to "AVIF", "4" to "JPEG XL",
    "5" to "HEIC", "9" to "HEIF", "7" to "GIF", "6" to "TIFF", "8" to "BMP",
)

private val CROPS = listOf("" to "Tidak", "16:9" to "16:9", "4:3" to "4:3", "1:1" to "Kotak", "9:16" to "9:16", "3:2" to "3:2")

private fun choices(vararg pairs: String) = pairs.map {
    val (value, name) = it.split('=', limit = 2)
    value to name
}

/** ';' dan '=' dipakai sebagai pemisah opsi di mesin Rust. */
private fun clean(text: String) = text.replace(";", "").replace("=", "").trim()

/** Panel berisi beberapa pilihan sekaligus; baru diterapkan setelah "Pakai". */
private class Draft(activity: Activity, title: String, var value: Settings, subtitle: String = "") {
    val sheet = Sheet(activity, title, subtitle)

    fun pick(title: String, key: String, list: List<Pair<String, String>>) {
        sheet.heading(title)
        sheet.chips(list, value.get(key)) { value = value.with(key, it) }
    }

    fun flag(title: String, key: String) =
        sheet.toggle(title, value.get(key) == "1") { value = value.with(key, if (it) "1" else "") }
}

/** Menu "Pengaturan lanjutan": satu kartu per urusan. */
fun addAdvanced(activity: Activity, parent: LinearLayout, video: Boolean, settings: Settings, apply: (Settings) -> Unit) {
    fun item(title: String, summary: String, onClick: () -> Unit) =
        parent.addView(activity.card(title, summary, onClick = onClick))

    fun used(vararg keys: String) = if (keys.any { settings.get(it).isNotEmpty() }) "Sudah diubah" else ""
    fun state(hint: String, vararg keys: String) = used(*keys).ifEmpty { hint }

    fun panel(title: String, subtitle: String = "", fill: Draft.() -> Unit) {
        val draft = Draft(activity, title, settings, subtitle)
        draft.fill()
        draft.sheet.primary("Pakai") { apply(draft.value) }
        draft.sheet.show()
    }

    if (video) {
        item("Potong durasi", state("Ambil sebagian video saja", "ss", "to")) {
            val sheet = Sheet(activity, "Potong durasi", "Isi dalam detik. Kosongkan kalau tidak perlu.")
            sheet.heading("Mulai dari detik ke")
            val from = sheet.input("0", settings.get("ss"), true)
            sheet.heading("Sampai detik ke")
            val to = sheet.input("akhir video", settings.get("to"), true)
            sheet.primary("Pakai") {
                apply(settings.with("ss", clean(from.text.toString())).with("to", clean(to.text.toString())))
            }
            sheet.show()
        }
        item("Suara", state("Hapus, ambil, atau atur volume", "mute", "extract", "acodec", "ab", "ar", "ac", "vol", "norm")) {
            panel("Suara") {
                sheet.heading("Mau diapakan?")
                val now = when {
                    value.get("mute") == "1" -> "mute"
                    value.get("extract") == "1" -> "extract"
                    else -> ""
                }
                sheet.chips(choices("=Biarkan", "mute=Hapus suara", "extract=Ambil suaranya saja"), now) {
                    value = value.with("mute", if (it == "mute") "1" else "").with("extract", if (it == "extract") "1" else "")
                }
                pick("Volume", "vol", choices("=Normal", "25=25%", "50=50%", "75=75%", "150=150%", "200=200%", "300=300%"))
                flag("Ratakan volume", "norm")
                pick("Format suara", "acodec", choices(
                    "=Otomatis", "aac=AAC", "mp3=MP3", "opus=Opus", "vorbis=Vorbis", "flac=FLAC", "alac=ALAC",
                    "pcm=WAV", "ac3=AC3", "eac3=E-AC3", "dts=DTS", "copy=Salin asli",
                ))
                pick("Kualitas suara", "ab", choices("=Otomatis", "64=64k", "96=96k", "128=128k", "192=192k", "256=256k", "320=320k"))
                pick("Sample rate", "ar", choices("=Asli", "22050=22 kHz", "44100=44,1 kHz", "48000=48 kHz"))
                pick("Speaker", "ac", choices("=Asli", "1=Mono", "2=Stereo", "6=5.1"))
            }
        }
    }
    item("Potong & putar", state("Potong pinggir, putar, atau balik", "crop", "rot", "hflip", "vflip")) {
        panel("Potong & putar") {
            pick("Potong jadi bentuk", "crop", CROPS)
            pick("Putar", "rot", choices("=Tidak", "90=Kanan", "180=Terbalik", "270=Kiri"))
            flag("Cermin kiri-kanan", "hflip")
            flag("Cermin atas-bawah", "vflip")
        }
    }
    item("Warna & ketajaman", state("Terang, kontras, warna, noise", "bright", "contrast", "sat", "sharp", "denoise", "stab")) {
        panel("Warna & ketajaman") {
            pick("Kecerahan", "bright", choices("-30=Gelap", "-15=Agak gelap", "=Normal", "15=Agak terang", "30=Terang"))
            pick("Kontras", "contrast", choices("75=Lembut", "=Normal", "115=Tegas", "130=Lebih tegas", "150=Kuat"))
            pick("Warna", "sat", choices("0=Hitam putih", "70=Pudar", "=Normal", "125=Cerah", "150=Sangat cerah"))
            pick("Pertajam", "sharp", choices("=Tidak", "1=Sedikit", "2=Kuat"))
            pick("Kurangi bintik (noise)", "denoise", choices("=Tidak", "1=Sedikit", "2=Kuat"))
            if (video) flag("Kurangi goyangan", "stab")
        }
    }
    item("Watermark", settings.get("wmtext").ifEmpty { "Tambahkan tulisan di hasil" }) {
        val draft = Draft(activity, "Watermark", settings, "Kosongkan tulisannya untuk menghapus.")
        draft.sheet.heading("Tulisan")
        val text = draft.sheet.input("contoh: @namaku", settings.get("wmtext"), false)
        draft.pick("Letak", "wmpos", choices("=Kanan bawah", "1=Kiri bawah", "2=Kanan atas", "3=Kiri atas", "4=Tengah"))
        draft.sheet.primary("Pakai") { apply(draft.value.with("wmtext", clean(text.text.toString()))) }
        draft.sheet.show()
    }
    if (video) {
        item("Format video", state("Codec, kecepatan, frame rate", "vcodec", "speed", "fps", "twopass", "lossless", "hw")) {
            panel("Format video", "Tidak perlu diubah kalau bingung.") {
                pick("Codec", "vcodec", choices(
                    "=H.264 (paling aman)", "h265=H.265 (lebih kecil)", "av1=AV1 (lambat)", "vp8=VP8", "vp9=VP9",
                    "mpeg4=MPEG-4", "mpeg2=MPEG-2", "prores=ProRes", "dnxhd=DNxHR", "copy=Salin asli",
                ))
                pick("Kecepatan proses", "speed", choices("cepat=Cepat", "=Seimbang", "lambat=Hasil lebih kecil"))
                pick("Kehalusan gerak (fps)", "fps", choices("=Asli", "60=60", "30=30", "24=24", "15=15"))
                flag("Pakai chip HP (lebih cepat)", "hw")
                flag("Dua kali proses (ukuran lebih pas)", "twopass")
                flag("Tanpa penurunan kualitas (lossless)", "lossless")
            }
        }
    }
    item(
        if (video) "Privasi" else "Latar & privasi",
        state(if (video) "Hapus info lokasi" else "Hapus latar polos atau info lokasi", "strip", "nobg", "lossless".takeIf { !video } ?: "strip"),
    ) {
        panel(if (video) "Privasi" else "Latar & privasi") {
            flag("Hapus info lokasi & data file", "strip")
            if (!video) {
                flag("Hapus latar belakang polos", "nobg")
                pick("Kepekaan hapus latar", "tol", choices("=Rendah", "30=Sedang", "60=Tinggi"))
                flag("Tanpa penurunan kualitas (lossless)", "lossless")
            }
        }
    }
}
