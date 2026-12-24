package nafa.nekolabs.compressbkp

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView
import nafa.nekolabs.compressbkp.Ui.button
import nafa.nekolabs.compressbkp.Ui.chips
import nafa.nekolabs.compressbkp.Ui.clickableBackground
import nafa.nekolabs.compressbkp.Ui.column
import nafa.nekolabs.compressbkp.Ui.dp
import nafa.nekolabs.compressbkp.Ui.gradient
import nafa.nekolabs.compressbkp.Ui.label
import nafa.nekolabs.compressbkp.Ui.lightBars
import nafa.nekolabs.compressbkp.Ui.round
import nafa.nekolabs.compressbkp.Ui.row
import java.io.File
import java.util.concurrent.Executors

/** Satu antrean untuk semua preview, supaya HP tidak mengerjakan banyak encode sekaligus. */
private val previewPool = Executors.newSingleThreadExecutor()

/** Layar pengaturan: setiap perubahan langsung dipreview. */
fun Activity.showEditor(video: Boolean, item: Item?, onClose: () -> Unit) {
    Editor(this, video, item, onClose).show()
}

private class Editor(
    private val activity: Activity,
    private val video: Boolean,
    private val item: Item?,
    private val onClose: () -> Unit,
) {
    private val dialog = Dialog(activity, Ui.theme)
    private val main = Handler(Looper.getMainLooper())
    private var settings = Jobs.settings(video)
    private var category = ""

    private val session = Engine.workDir(activity)
    private var input: File? = null
    private var outputDir: File? = null
    @Volatile private var generation = 0
    @Volatile private var closed = false

    private var resultFile: File? = null
    private var showOriginal = false
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var sourceInfo = ""
    private var duration = 0.0
    private var sourceKbps = 0
    private var resultInfo = ""

    private val stage = FrameLayout(activity)
    private val busy = ProgressBar(activity)
    private val info = activity.label("", 12f, Ui.muted)
    private val options = activity.column()
    private val refresh = Runnable { render() }

    fun show(): Unit = with(activity) {
        val root = column().apply { setBackgroundColor(Ui.background); fitsSystemWindows = true }
        val bar = row().apply { setPadding(dp(16), dp(12), dp(16), dp(8)) }
        val title = column()
        title.addView(label("Atur hasil", 20f, Ui.accent, true))
        title.addView(label(item?.name ?: "Tambahkan file untuk melihat preview", 12f, Ui.muted).apply { maxLines = 1 })
        bar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(bar)

        if (item != null) {
            stage.background = round(0xFF0D1326.toInt(), 16)
            stage.clipToOutline = true
            val height = (resources.displayMetrics.heightPixels * 0.34).toInt()
            root.addView(stage, LinearLayout.LayoutParams(-1, height).apply { setMargins(dp(12), 0, dp(12), 0) })
            val compare = chips(listOf("Sesudah", "Sebelum"), 0) { showOriginal = it == 1; display() }
            root.addView(compare.apply { setPadding(dp(9), dp(8), dp(9), 0) })
            info.setPadding(dp(16), dp(6), dp(16), dp(2))
            root.addView(info)
        }

        options.setPadding(dp(16), dp(4), dp(16), dp(24))
        root.addView(ScrollView(this).apply { addView(options) }, LinearLayout.LayoutParams(-1, 0, 1f))
        buildOptions()
        root.addView(
            button("Selesai", gradient()) { dialog.dismiss() },
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(8), dp(16), dp(10)) },
        )

        dialog.setContentView(root)
        dialog.window?.lightBars()
        dialog.setOnDismissListener {
            closed = true
            generation++
            main.removeCallbacks(refresh)
            Jobs.setSettings(video, settings)
            Prefs.saveMedia()
            // dijalankan setelah pekerjaan yang masih berjalan selesai
            previewPool.execute { session.deleteRecursively() }
            onClose()
        }
        dialog.show()
        load()
    }

    private fun alive(token: Int) = !closed && token == generation

    /** Salin file sekali, baca info sumber, lalu buat preview pertama. */
    private fun load() {
        val file = item ?: return
        info.text = "Menyiapkan file…"
        stage.addView(busy, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        previewPool.execute {
            if (closed) return@execute
            val result = runCatching {
                val copy = Engine.copy(activity, file, session)
                val prepared = Engine.prepare(file, copy, session)
                if (video) {
                    val v = Engine.call(activity, file, prepared, session, NativeEngine.INFO, settings, { !closed })
                        .split(',')
                    sourceWidth = v[0].toInt()
                    sourceHeight = v[1].toInt()
                    duration = v[5].toDouble()
                    sourceKbps = v[4].toInt()
                    val mbps = v[4].toInt() / 1000.0
                    sourceInfo = "${v[0]}×${v[1]} · ${"%.0f".format(v[2].toDouble())} fps · ${v[3].uppercase()} · " +
                        "${"%.1f".format(mbps)} Mbps · ${orientation()}"
                } else {
                    runCatching {
                        ImageDecoder.decodeBitmap(ImageDecoder.createSource(prepared)) { decoder, header, _ ->
                            sourceWidth = header.size.width
                            sourceHeight = header.size.height
                            decoder.setTargetSize(1, 1)
                        }
                    }
                    sourceInfo = if (sourceWidth > 0) "$sourceWidth×$sourceHeight · ${orientation()}"
                    else file.extension.uppercase()
                }
                prepared
            }
            main.post {
                if (closed) return@post
                result.onSuccess { input = it; buildOptions(); render() }
                    .onFailure { stage.removeView(busy); info.text = "Tidak bisa dibaca: ${it.message}" }
            }
        }
    }

    private fun orientation() = when {
        sourceWidth > sourceHeight -> "lanskap"
        sourceWidth < sourceHeight -> "potret"
        else -> "persegi"
    }

    private fun changed() {
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, 350)
    }

    private fun render() {
        val source = input ?: return
        val file = item ?: return
        val token = ++generation
        val current = settings
        if (busy.parent == null) stage.addView(busy, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        info.text = "Membuat preview…"
        previewPool.execute {
            if (!alive(token)) return@execute
            val dir = File(session, "out$token").apply { mkdirs() }
            val result = runCatching {
                val mode = if (video) NativeEngine.SAMPLE_VIDEO else NativeEngine.IMAGE
                val path = Engine.call(activity, file, source, dir, mode, current, { alive(token) })
                File(path) to describe(File(path))
            }
            main.post {
                if (!alive(token)) {
                    dir.deleteRecursively()
                    return@post
                }
                stage.removeView(busy)
                result.onSuccess { (output, text) ->
                    val old = outputDir
                    outputDir = dir
                    resultFile = output
                    resultInfo = text
                    display()
                    old?.deleteRecursively()
                }.onFailure { info.text = "Preview gagal: ${it.message}" }
            }
        }
    }

    private fun describe(output: File): String {
        var width = 0
        var height = 0
        if (output.extension in setOf("mp4", "webm", "mkv", "mov")) {
            val meta = MediaMetadataRetriever()
            try {
                meta.setDataSource(output.path)
                width = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0
                height = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0
            } finally {
                meta.release()
            }
        } else {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(output)) { decoder, header, _ ->
                    width = header.size.width
                    height = header.size.height
                    decoder.setTargetSize(1, 1)
                }
            }
        }
        val dimension = if (width > 0) "$width×$height · " else ""
        if (!video) return "Hasil: ${formatSize(output.length())} (asli ${formatSize(item!!.size)}) · $dimension".trimEnd(' ', '·')
        val sample = if (duration > 0) minOf(3.0, duration) else 3.0
        if (duration <= 0) return "${dimension}cuplikan 3 detik"
        val total = formatSize((output.length() / sample * duration).toLong())
        return "Perkiraan hasil: $total (asli ${formatSize(item!!.size)})\n${dimension}cuplikan 3 detik"
    }

    /** Tampilkan hasil atau aslinya di panggung preview. */
    private fun display() {
        val file = item ?: return
        val source = input ?: return
        val shown = (if (showOriginal) source else resultFile) ?: return
        info.text = if (showOriginal) "Asli: $sourceInfo" else resultInfo + if (video) "" else "\nKetuk gambar untuk memperbesar"
        stage.removeAllViews()
        if (video && (showOriginal || shown.extension in setOf("mp4", "webm", "mkv", "mov"))) {
            val player = VideoView(activity)
            stage.addView(player, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            player.setZOrderOnTop(true)
            player.loopFirstSeconds()
            player.setOnErrorListener { _, _, _ ->
                stage.removeAllViews()
                val image = ImageView(activity)
                stage.addView(image)
                still(image, shown, true)
                info.append("\nFormat ini tidak bisa diputar Android, hanya gambar")
                true
            }
            player.setVideoURI(Uri.fromFile(shown))
        } else if (!video) {
            val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            stage.addView(image)
            image.setOnClickListener {
                val zoom = if (image.scaleX > 1f) 1f else 3f
                image.scaleX = zoom
                image.scaleY = zoom
            }
            previewPool.execute {
                val drawable: Drawable? = runCatching {
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(shown)) { decoder, header, _ ->
                        val longest = maxOf(header.size.width, header.size.height)
                        if (longest > 4096) decoder.setTargetSampleSize(longest / 4096 + 1)
                    }
                }.getOrNull()
                main.post {
                    if (drawable != null) {
                        image.setImageDrawable(drawable)
                        (drawable as? Animatable)?.start()
                    } else {
                        // format yang tidak dikenal Android: digambar oleh mesin sendiri
                        still(image, shown, false)
                    }
                }
            }
        } else {
            stage.addView(activity.label("Hasil audio (.${shown.extension})", 14f, Ui.onAccent).apply { gravity = Gravity.CENTER })
        }
    }

    private fun still(image: ImageView, shown: File, isVideo: Boolean) {
        val file = item ?: return
        previewPool.execute {
            if (closed) return@execute
            val dir = File(session, "still${System.nanoTime()}").apply { mkdirs() }
            val bitmap: Bitmap? = runCatching {
                val mode = if (isVideo) NativeEngine.PREVIEW_VIDEO else NativeEngine.PREVIEW_IMAGE
                BitmapFactory.decodeFile(Engine.call(activity, file, shown, dir, mode, Settings(), { !closed }))
            }.getOrNull()
            dir.deleteRecursively()
            main.post { image.setImageBitmap(bitmap) }
        }
    }

    private fun apply(value: Settings): Unit {
        settings = value
        buildOptions()
        changed()
    }

    private fun number(value: Float) = if (value % 1f == 0f) value.toInt().toString() else value.toString()

    /** Target ukuran / bitrate yang sedang dipakai; kosong = otomatis. */
    private fun sizeText(): String {
        val mb = settings.get("mb").toFloatOrNull() ?: settings.resolution.targetMb
        val kbps = settings.get("kbps").toIntOrNull() ?: settings.resolution.kbps
        return when {
            mb > 0f -> "Sekitar ${number(mb)} MB"
            kbps > 0 -> "Bitrate $kbps kbps"
            else -> "Otomatis mengikuti kualitas"
        }
    }

    private fun resolutionText(): String {
        val r = settings.resolution
        return when {
            r.targetMb > 0f || r.kbps > 0 || r.label == "Asli" -> "Sama seperti asli"
            r.label == "Auto Pintar" -> "Otomatis"
            else -> r.label.replace("\n", " · ")
        }
    }

    private fun use(resolution: Resolution, crop: Boolean = false): Unit =
        apply(settings.copy(resolution = resolution, fit = if (crop) Resolution.CROP else Resolution.INSIDE))

    private fun sizeSheet(mode: String): Unit = with(activity) {
        val original = item?.let { "Ukuran file asli: ${formatSize(it.size)}" } ?: ""
        val sheet = Sheet(this, "Ukuran file", original)
        sheet.chips(listOf("" to "Otomatis", "size" to "Tentukan MB", "abr" to "Bitrate (ahli)"), mode) {
            if (it != mode) {
                sheet.dismiss()
                sizeSheet(it)
            }
        }
        var field: EditText? = null
        var constant = settings.get("rc") == "cbr"
        when (mode) {
            "size" -> {
                sheet.heading("Mau jadi berapa MB?")
                val input = sheet.input("contoh: 25", settings.get("mb"), true)
                sheet.note("Atau pilih cepat:")
                sheet.chips(listOf("8", "16", "25", "50", "100").map { it to "$it MB" }, settings.get("mb")) {
                    input.setText(it)
                }
                field = input
            }
            "abr" -> {
                sheet.heading("Bitrate video (kbps)")
                field = sheet.input("contoh: 2500", settings.get("kbps"), true)
                sheet.toggle("Bitrate tetap (CBR)", constant) { constant = it }
            }
            else -> sheet.note("Ukuran hasil mengikuti pilihan kualitas. Cocok untuk kebanyakan orang.")
        }
        sheet.primary("Pakai") {
            val value = field?.text?.toString()?.toFloatOrNull()?.takeIf { it >= 0.1f }
            var next = settings.with("rc", "").with("mb", "").with("kbps", "")
            if (next.resolution.targetMb > 0f || next.resolution.kbps > 0) next = next.copy(resolution = Resolution())
            if (value != null && mode == "size") next = next.with("rc", "size").with("mb", number(value))
            if (value != null && mode == "abr") {
                next = next.with("rc", if (constant) "cbr" else "abr").with("kbps", value.toInt().toString())
            }
            apply(next)
        }
        sheet.show()
    }

    private fun resolutionSheet(): Unit = with(activity) {
        val sheet = Sheet(this, "Resolusi", "Makin kecil resolusi, makin kecil ukuran file.")
        val metrics = resources.displayMetrics
        val auto = Resolutions.list(video, Resolutions.AUTO, metrics.widthPixels, metrics.heightPixels)
        val current = settings.resolution.label
        fun add(title: String, hint: String, resolution: Resolution) =
            sheet.option(title, hint, resolution.label == current) { use(resolution) }
        add("Sama seperti asli", "Tidak diubah", Resolution())
        add("Otomatis", "Disarankan, aplikasi yang atur", auto[0])
        val sizes = Resolutions.list(video, if (video) "Video" else "Foto", metrics.widthPixels, metrics.heightPixels)
        val common = if (video) listOf(
            Triple(1920, "Full HD (1080p)", "Tajam"),
            Triple(1280, "HD (720p)", "Pas untuk dibagikan"),
            Triple(854, "480p", "Hemat"),
            Triple(640, "360p", "Sangat kecil"),
        ) else listOf(
            Triple(4000, "Besar (4000 px)", "Untuk dicetak"),
            Triple(2048, "Sedang (2048 px)", "Pas untuk dibagikan"),
            Triple(1280, "Kecil (1280 px)", "Hemat"),
            Triple(640, "Sangat kecil (640 px)", "Untuk kirim cepat"),
        )
        for ((width, title, hint) in common) sizes.firstOrNull { it.width == width }?.let { add(title, hint, it) }
        add("Pas layar HP ini", "", auto[2])
        sheet.option("Ukuran lainnya", "144p sampai 8K, kotak, 9:16, dan lain-lain") { moreSheet(category) }
        sheet.option("Ketik sendiri", "Lebar, tinggi, atau persen") { customSheet() }
        sheet.show()
    }

    private fun moreSheet(group: String): Unit = with(activity) {
        val names = Resolutions.categories(video).filter { it != Resolutions.AUTO && it != Resolutions.CUSTOM }
        val shown = if (group in names) group else names.first()
        val ratio = shown.contains(':')
        val sheet = Sheet(this, "Ukuran lainnya", if (ratio) "Gambar dipotong supaya bentuknya pas." else "")
        sheet.chips(names.map { it to it }, shown) {
            if (it != shown) {
                sheet.dismiss()
                category = it
                moreSheet(it)
            }
        }
        sheet.heading("Pilih ukuran")
        val metrics = resources.displayMetrics
        val list = Resolutions.list(video, shown, metrics.widthPixels, metrics.heightPixels)
        sheet.chips(list.map { it.label to it.label.replace("\n", " · ") }, settings.resolution.label) { label ->
            sheet.dismiss()
            list.firstOrNull { it.label == label }?.let { use(it, ratio) }
        }
        sheet.show()
    }

    private fun customSheet(): Unit = with(activity) {
        val sheet = Sheet(this, "Ketik sendiri", "Isi salah satu saja juga boleh.")
        sheet.heading("Lebar dan tinggi (px)")
        val width = sheet.input("Lebar", "", true)
        val height = sheet.input("Tinggi", "", true)
        sheet.heading("Atau persen dari asli")
        val percent = sheet.input("contoh: 50", "", true)
        fun value(field: EditText, max: Int) = field.text.toString().toFloatOrNull()?.toInt()?.coerceIn(0, max) ?: 0
        sheet.primary("Pakai") {
            val p = value(percent, 400)
            val w = value(width, 16384)
            val h = value(height, 16384)
            if (p > 0) {
                settings = settings.copy(upscale = p > 100 || settings.upscale)
                use(Resolution("$p% dari asli", Resolution.PERCENT, percent = p))
            } else if (w > 0 || h > 0) {
                settings = settings.copy(upscale = true)
                use(Resolution("${if (w > 0) w else "auto"}×${if (h > 0) h else "auto"}", Resolution.BOX, w, h))
            }
        }
        sheet.show()
    }

    private fun buildOptions(): Unit = with(activity) {
        options.removeAllViews()
        options.addView(label("Mau hasil yang bagaimana?", 15f, bold = true).apply { setPadding(0, dp(8), 0, dp(2)) })
        val quality = settings.resolution.forcedQuality.takeIf { it > 0 } ?: settings.quality
        fun setQuality(value: Int) =
            settings.copy(quality = value, resolution = settings.resolution.copy(forcedQuality = 0))
        val presets = row()
        for ((value, name, hint) in listOf(
            Triple(50, "Kecil", "hemat memori"),
            Triple(70, "Seimbang", "disarankan"),
            Triple(90, "Tajam", "file lebih besar"),
        )) {
            val on = quality == value
            val box = column().apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(12), dp(4), dp(12))
                clickableBackground(if (on) gradient(16) else round(Ui.card, 16))
                setOnClickListener { apply(setQuality(value)) }
            }
            box.addView(label(name, 15f, if (on) Ui.onAccent else Ui.text, true).apply { gravity = Gravity.CENTER })
            box.addView(label(hint, 11f, if (on) Ui.onAccent else Ui.muted).apply { gravity = Gravity.CENTER })
            presets.addView(box, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(6), dp(3), 0) })
        }
        options.addView(presets)

        options.addView(card("Resolusi", resolutionText()) { resolutionSheet() })
        if (video) {
            options.addView(card("Ukuran file", sizeText()) {
                val mode = when {
                    settings.get("mb").isNotEmpty() -> "size"
                    settings.get("kbps").isNotEmpty() -> "abr"
                    else -> ""
                }
                sizeSheet(mode)
            })
        } else {
            val name = IMAGE_FORMATS.firstOrNull { it.first == settings.imageFormat.toString() }?.second ?: ""
            options.addView(card("Format foto", name) {
                val sheet = Sheet(activity, "Format foto", "Pilih Otomatis kalau bingung. Animasi: WebP atau GIF.")
                sheet.chips(IMAGE_FORMATS, settings.imageFormat.toString()) {
                    sheet.dismiss()
                    apply(settings.copy(imageFormat = it.toInt()))
                }
                sheet.show()
            })
        }

        options.addView(label(if (advanced) "Pengaturan lanjutan  ▴" else "Pengaturan lanjutan  ▾", 15f, Ui.accent, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(10))
            setOnClickListener { advanced = !advanced; buildOptions() }
        })
        if (!advanced) return

        val exact = label("Kualitas persis: $quality", 13f, Ui.muted)
        options.addView(exact)
        options.addView(SeekBar(this).apply {
            max = 99
            progress = quality - 1
            progressTintList = android.content.res.ColorStateList.valueOf(Ui.accent)
            thumbTintList = progressTintList
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) exact.text = "Kualitas persis: ${value + 1}"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar) = apply(setQuality(bar.progress + 1))
            })
        })
        if (settings.resolution.kind != Resolution.ORIGINAL) {
            options.addView(label("Kalau bentuknya beda", 13f, Ui.muted).apply { setPadding(0, dp(8), 0, dp(6)) })
            options.addView(choiceChips(listOf("0" to "Utuh", "1" to "Potong", "2" to "Tarik"), settings.fit.toString()) {
                settings = settings.copy(fit = it.toInt())
                changed()
            })
            options.addView(toggleRow("Boleh diperbesar dari aslinya", settings.upscale) {
                settings = settings.copy(upscale = it)
                changed()
            })
        }
        addAdvanced(activity, options, video, settings) { apply(it) }
    }

    private var advanced = false
}
