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
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
    private var category = Resolutions.AUTO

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
        title.addView(label("Atur & preview", 20f, Ui.accent, true))
        title.addView(label(item?.name ?: "Tambahkan file untuk melihat preview", 12f, Ui.muted).apply { maxLines = 1 })
        bar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(button("Selesai", gradient(12)) { dialog.dismiss() })
        root.addView(bar)

        if (item != null) {
            stage.background = round(0xFF0D1326.toInt(), 16)
            stage.clipToOutline = true
            val height = (resources.displayMetrics.heightPixels * 0.34).toInt()
            root.addView(stage, LinearLayout.LayoutParams(-1, height).apply { setMargins(dp(12), 0, dp(12), 0) })
            val compare = chips(listOf("Hasil", "Asli"), 0) { showOriginal = it == 1; display() }
            root.addView(compare.apply { setPadding(dp(9), dp(8), dp(9), 0) })
            info.setPadding(dp(16), dp(6), dp(16), dp(2))
            root.addView(info)
        }

        options.setPadding(dp(16), dp(4), dp(16), dp(24))
        root.addView(ScrollView(this).apply { addView(options) }, LinearLayout.LayoutParams(-1, 0, 1f))
        buildOptions()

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
        info.text = "Asli: $sourceInfo\nMembuat preview…"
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
        if (!video) return "$dimension${formatSize(output.length())} (asli ${formatSize(item!!.size)})"
        val sample = if (duration > 0) minOf(3.0, duration) else 3.0
        val estimate = if (duration > 0) " · perkiraan ${formatSize((output.length() / sample * duration).toLong())}" +
            " (asli ${formatSize(item!!.size)})" else ""
        return "$dimension cuplikan 3 detik$estimate"
    }

    /** Tampilkan hasil atau aslinya di panggung preview. */
    private fun display() {
        val file = item ?: return
        val source = input ?: return
        val shown = (if (showOriginal) source else resultFile) ?: return
        info.text = "Asli: $sourceInfo\nHasil: $resultInfo" + if (video) "" else "\nKetuk gambar untuk zoom 3×"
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

    private fun choose(resolution: Resolution): Unit {
        when (resolution.label) {
            "Target ukuran…" -> askNumber("Target ukuran (MB)") {
                apply(settings.copy(resolution = Resolution("Target ${it} MB", targetMb = it)))
            }
            "Target bitrate…" -> askNumber("Target bitrate video (kbps)") {
                apply(settings.copy(resolution = Resolution("Target ${it.toInt()} kbps", kbps = it.toInt())))
            }
            else -> {
                // pilihan rasio otomatis memakai "Potong" agar rasionya persis
                val ratio = category.contains(':')
                apply(settings.copy(resolution = resolution, fit = if (ratio) Resolution.CROP else Resolution.INSIDE))
            }
        }
    }

    private fun askNumber(title: String, done: (Float) -> Unit) {
        val field = number(title)
        android.app.AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(field)
            .setPositiveButton("Pakai") { _, _ ->
                field.text.toString().toFloatOrNull()?.takeIf { it >= 0.1f }?.let(done)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun number(hint: String) = EditText(activity).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        textSize = 14f
    }

    private fun title(value: String) = with(activity) {
        label(value, 13f, Ui.muted, true).apply { setPadding(0, dp(12), 0, dp(6)) }
    }

    private fun buildOptions(): Unit = with(activity) {
        options.removeAllViews()
        recommendation()?.let { (text, better) ->
            options.addView(title("Rekomendasi"))
            options.addView(button("$text  ·  Pakai", round(Ui.chip)) { apply(better) })
        }
        val shownQuality = settings.resolution.forcedQuality.takeIf { it > 0 } ?: settings.quality
        val quality = title("Kualitas: $shownQuality")
        options.addView(quality)
        options.addView(SeekBar(this).apply {
            max = 99
            progress = shownQuality - 1
            isEnabled = settings.resolution.forcedQuality == 0
            progressTintList = android.content.res.ColorStateList.valueOf(Ui.accent)
            thumbTintList = progressTintList
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    settings = settings.copy(quality = value + 1)
                    quality.text = "Kualitas: ${value + 1}"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) = changed()
            })
        })

        if (!video) {
            options.addView(title("Format hasil (animasi: WebP/GIF)"))
            options.addView(picker("Format", IMAGE_FORMATS, settings.imageFormat.toString()) {
                apply(settings.copy(imageFormat = it.toInt()))
            })
        }

        options.addView(title("Resolusi: ${settings.resolution.label.replace("\n", " · ")}"))
        val tabs = row()
        for (name in Resolutions.categories(video)) {
            val active = name == category
            val tab = label(name, 13f, if (active) Ui.onAccent else Ui.text, true).apply {
                setPadding(dp(14), dp(9), dp(14), dp(9))
                clickableBackground(if (active) gradient(20) else round(Ui.chip, 20))
                setOnClickListener { category = name; buildOptions() }
            }
            tabs.addView(tab, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        options.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabs)
        })

        if (category == Resolutions.CUSTOM) {
            buildCustom()
        } else {
            val metrics = resources.displayMetrics
            val list = Resolutions.list(video, category, metrics.widthPixels, metrics.heightPixels)
            list.chunked(if (category == Resolutions.AUTO) 2 else 3).forEach { group ->
                val line = row().apply { setPadding(0, dp(6), 0, 0) }
                val columns = if (category == Resolutions.AUTO) 2 else 3
                for (i in 0 until columns) {
                    val resolution = group.getOrNull(i)
                    val view: View = if (resolution == null) View(this) else {
                        val active = resolution.label == settings.resolution.label
                        label(resolution.label, 12f, if (active) Ui.onAccent else Ui.text, active).apply {
                            gravity = Gravity.CENTER
                            minHeight = dp(48)
                            clickableBackground(if (active) gradient(12) else round(Ui.card, 12))
                            setOnClickListener { choose(resolution) }
                        }
                    }
                    line.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
                }
                options.addView(line)
            }
        }

        options.addView(title("Cara menyesuaikan"))
        options.addView(chips(listOf("Pas (rasio asli)", "Potong", "Regangkan"), settings.fit) {
            settings = settings.copy(fit = it)
            changed()
        })
        options.addView(CheckBox(this).apply {
            text = "Izinkan memperbesar (upscale)"
            setTextColor(Ui.text)
            isChecked = settings.upscale
            setOnCheckedChangeListener { _, on ->
                settings = settings.copy(upscale = on)
                changed()
            }
        })
        addSections(activity, options, video, settings) { apply(it) }
    }

    /** Saran dari resolusi, bitrate, dan ukuran sumber. */
    private fun recommendation(): Pair<String, Settings>? {
        val file = item ?: return null
        if (sourceWidth <= 0) return null
        val big = minOf(sourceWidth, sourceHeight) > 1080
        return if (video) {
            val heavy = sourceKbps > 8000
            val resolution = if (big) Resolution("1080p Full HD", Resolution.BOX, 1920, 1080, followOrientation = true)
            else Resolution()
            val text = (if (big) "1080p" else "Resolusi asli") + " · " + (if (heavy) "H.265" else "H.264") + " · kualitas 65"
            text to settings.copy(quality = 65, resolution = resolution).with("vcodec", if (heavy) "h265" else "h264")
        } else {
            val heavy = file.size > 3L shl 20
            val resolution = if (heavy) Resolution("Auto Pintar", Resolution.BOX, 2560, 2560, forcedFit = Resolution.INSIDE)
            else Resolution()
            val text = (if (heavy) "Maks 2560 px" else "Resolusi asli") + " · format otomatis · kualitas 78"
            text to settings.copy(quality = 78, imageFormat = 10, resolution = resolution)
        }
    }

    private var customMode = 0

    private fun buildCustom(): Unit = with(activity) {
        options.addView(chips(listOf("Ukuran", "Persen", "Batas"), customMode) {
            customMode = it
            buildOptions()
        }.apply { setPadding(0, dp(8), 0, 0) })
        fun use(resolution: Resolution) = apply(settings.copy(resolution = resolution))
        fun value(field: EditText) = field.text.toString().toFloatOrNull()?.toInt()?.coerceIn(0, 16384) ?: 0

        when (customMode) {
            0 -> {
                val width = number("Lebar (px)")
                val height = number("Tinggi (px)")
                val lock = CheckBox(this).apply { text = "Kunci rasio aspek"; setTextColor(Ui.text); isChecked = true }
                var filling = false
                // rasio terkunci: isi satu sisi, sisi lain dihitung dari sumber
                fun link(from: EditText, to: EditText, ratio: () -> Double) =
                    from.addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun afterTextChanged(s: Editable?) {
                            if (filling || !lock.isChecked || sourceWidth <= 0 || sourceHeight <= 0) return
                            filling = true
                            val n = value(from)
                            to.setText(if (n > 0) Math.round(n * ratio()).toString() else "")
                            filling = false
                        }
                    })
                link(width, height) { sourceHeight.toDouble() / sourceWidth }
                link(height, width) { sourceWidth.toDouble() / sourceHeight }
                options.addView(width)
                options.addView(height)
                options.addView(lock)
                options.addView(button("Terapkan", gradient(12)) {
                    val w = value(width)
                    val h = value(height)
                    if (w > 0 || h > 0) {
                        val fit = if (lock.isChecked) Resolution.INSIDE else Resolution.STRETCH
                        val text = "Custom ${if (w > 0) w else "auto"}×${if (h > 0) h else "auto"}"
                        settings = settings.copy(upscale = true)
                        use(Resolution(text, Resolution.BOX, w, h, forcedFit = fit))
                    }
                })
            }
            1 -> {
                val percent = number("Persen dari ukuran asli, mis. 50")
                options.addView(percent)
                options.addView(button("Terapkan", gradient(12)) {
                    val p = value(percent).coerceIn(0, 400)
                    if (p > 0) {
                        if (p > 100) settings = settings.copy(upscale = true)
                        use(Resolution("Custom $p%", Resolution.PERCENT, percent = p))
                    }
                })
            }
            else -> {
                val width = number("Lebar maksimum (px)")
                val height = number("Tinggi maksimum (px)")
                val minimum = number("Sisi pendek minimum (px, opsional)")
                options.addView(width)
                options.addView(height)
                options.addView(minimum)
                options.addView(button("Terapkan", gradient(12)) {
                    val w = value(width)
                    val h = value(height)
                    if (w > 0 || h > 0) {
                        val text = "Maks ${if (w > 0) w else "∞"}×${if (h > 0) h else "∞"}"
                        use(Resolution(text, Resolution.BOX, w, h, minSide = value(minimum), forcedFit = Resolution.INSIDE))
                    }
                })
            }
        }
        options.addView(button("Pertahankan resolusi asli", round(Ui.chip)) { use(Resolution()) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }
}
