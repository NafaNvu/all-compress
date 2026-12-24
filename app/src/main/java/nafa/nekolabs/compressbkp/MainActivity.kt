package nafa.nekolabs.compressbkp

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import nafa.nekolabs.compressbkp.Ui.button
import nafa.nekolabs.compressbkp.Ui.chips
import nafa.nekolabs.compressbkp.Ui.clickableBackground
import nafa.nekolabs.compressbkp.Ui.column
import nafa.nekolabs.compressbkp.Ui.dp
import nafa.nekolabs.compressbkp.Ui.gradient
import nafa.nekolabs.compressbkp.Ui.label
import nafa.nekolabs.compressbkp.Ui.round
import nafa.nekolabs.compressbkp.Ui.row
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var videoTab = true
    private lateinit var list: ListView
    private lateinit var header: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var start: TextView
    private lateinit var summary: TextView
    private val adapter = Adapter()
    private val handler = Handler(Looper.getMainLooper())
    private var lastSnapshot = ""

    private val refresh = object : Runnable {
        override fun run() {
            val snapshot = Jobs.list(videoTab).joinToString { "${it.state}${it.percent}" } + Jobs.running
            if (snapshot != lastSnapshot) {
                lastSnapshot = snapshot
                adapter.notifyDataSetChanged()
            }
            summary.text = Jobs.summary
            summary.visibility = if (Jobs.summary.isEmpty()) View.GONE else View.VISIBLE
            start.text = when {
                Jobs.running -> "Batalkan"
                Jobs.list(videoTab).isEmpty() -> if (videoTab) "Pilih video" else "Pilih foto"
                else -> "Kompres ${Jobs.list(videoTab).size} ${if (videoTab) "video" else "foto"}"
            }
            handler.postDelayed(this, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.background
        window.navigationBarColor = Ui.card

        val root = column().apply { setBackgroundColor(Ui.background); fitsSystemWindows = true }
        header = column()
        list = ListView(this).apply {
            divider = null
            selector = android.graphics.drawable.ColorDrawable(0)
            setPadding(dp(16), 0, dp(16), dp(8))
            clipToPadding = false
            addHeaderView(header, null, false)
            adapter = this@MainActivity.adapter
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))

        summary = label("", 13f, Ui.success).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
        root.addView(summary)
        start = button("", gradient()) { toggle() }
        root.addView(start, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(10), dp(16), dp(10)) })
        tabs = row().apply { setBackgroundColor(Ui.card); setPadding(dp(8), dp(8), dp(8), dp(8)) }
        root.addView(tabs)
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        build()
        if (savedInstanceState == null) receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun settings() = if (videoTab) Jobs.videoSettings else Jobs.photoSettings

    private fun update(change: Settings.() -> Settings) {
        if (videoTab) Jobs.videoSettings = Jobs.videoSettings.change()
        else Jobs.photoSettings = Jobs.photoSettings.change()
    }

    /** Membangun ulang header dan tab sesuai menu aktif. */
    private fun build() {
        header.removeAllViews()
        header.setPadding(0, dp(20), 0, dp(8))
        header.addView(label(if (videoTab) "Kompres Video" else "Kompres Foto", 26f, bold = true))
        header.addView(label("All Compress · diproses di HP, tanpa internet", 13f, Ui.muted))

        val panel = column().apply { background = round(Ui.card, 20); setPadding(dp(13), dp(14), dp(13), dp(14)) }
        fun title(value: String) = label(value, 13f, Ui.muted).apply { setPadding(dp(3), dp(10), 0, dp(6)) }

        val quality = title("Kualitas: ${settings().quality}")
        panel.addView(quality)
        panel.addView(SeekBar(this).apply {
            max = 99
            progress = settings().quality - 1
            progressTintList = android.content.res.ColorStateList.valueOf(Ui.accent)
            thumbTintList = progressTintList
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    update { copy(quality = value + 1) }
                    quality.text = "Kualitas: ${value + 1}"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        })
        val sizes = if (videoTab) listOf(0, 1080, 720, 480) else listOf(0, 4096, 2048, 1280)
        panel.addView(title(if (videoTab) "Resolusi" else "Sisi terpanjang"))
        panel.addView(chips(
            sizes.map { if (it == 0) "Asli" else if (videoTab) "${it}p" else "$it" },
            sizes.indexOf(settings().size).coerceAtLeast(0),
        ) { update { copy(size = sizes[it]) } })
        if (!videoTab) {
            panel.addView(title("Format hasil (animasi selalu WebP)"))
            panel.addView(chips(listOf("JPEG", "WebP", "AVIF"), settings().imageFormat) {
                update { copy(imageFormat = it) }
            })
        }
        header.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        val actions = row().apply { setPadding(0, dp(12), 0, dp(4)) }
        actions.addView(
            button("+ Tambah file", round(Ui.chip)) { pick() },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        actions.addView(
            button("Kosongkan", round(Ui.card)) {
                if (!Jobs.running) {
                    Jobs.list(videoTab).clear()
                    Jobs.summary = ""
                    adapter.notifyDataSetChanged()
                }
            },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) },
        )
        header.addView(actions)

        tabs.removeAllViews()
        for ((name, isVideo) in listOf("▶  Video" to true, "▣  Foto" to false)) {
            val tab = label(name, 15f, if (isVideo == videoTab) Ui.text else Ui.muted, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
                clickableBackground(if (isVideo == videoTab) gradient() else round(Ui.card))
                setOnClickListener {
                    if (videoTab != isVideo) {
                        videoTab = isVideo
                        build()
                    }
                }
            }
            tabs.addView(tab, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        lastSnapshot = ""
        adapter.notifyDataSetChanged()
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = Jobs.list(videoTab).size
        override fun getItem(position: Int) = Jobs.list(videoTab)[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = getItem(position)
            val context = this@MainActivity
            val outer = column().apply { setPadding(0, dp(5), 0, dp(5)) }
            val card = column().apply {
                setPadding(dp(10), dp(10), dp(10), dp(10))
                clickableBackground(round(Ui.card))
                setOnClickListener { showPreview(item) }
            }
            val line = row()

            val frame = FrameLayout(context).apply { background = round(Ui.chip, 12); clipToOutline = true }
            val bitmap = Thumbs.get(context, item) { notifyDataSetChanged() }
            if (bitmap == null) {
                frame.addView(label(item.extension.uppercase(), 13f, Ui.muted, true).apply { gravity = Gravity.CENTER })
            } else {
                frame.addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(bitmap)
                })
            }
            line.addView(frame, LinearLayout.LayoutParams(dp(76), dp(76)))

            val texts = column().apply { setPadding(dp(12), 0, dp(8), 0) }
            texts.addView(label(item.name, 14f, bold = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.MIDDLE
            })
            texts.addView(label("${item.extension.uppercase()} · ${formatSize(item.size)}", 12f, Ui.muted))
            val (status, color) = when (item.state) {
                State.WAITING -> "Ketuk untuk preview" to Ui.muted
                State.WORKING -> "Memproses… ${item.percent}%" to Ui.accent
                State.DONE -> item.message to Ui.success
                State.FAILED -> item.message.take(200) to Ui.error
            }
            texts.addView(label(status, 12f, color))
            line.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))

            line.addView(label("✕", 16f, Ui.muted).apply {
                setPadding(dp(10), dp(10), dp(6), dp(10))
                setOnClickListener {
                    if (!Jobs.running) {
                        Jobs.list(videoTab).remove(item)
                        notifyDataSetChanged()
                    }
                }
            })
            card.addView(line)
            if (item.state == State.WORKING) {
                card.addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    progress = item.percent
                    progressTintList = android.content.res.ColorStateList.valueOf(Ui.accent)
                })
            }
            outer.addView(card)
            return outer
        }
    }

    /** File yang dikirim lewat menu "Bagikan". */
    @Suppress("DEPRECATION")
    private fun receive(intent: Intent) {
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList<Uri>()
            else -> return
        }
        if (uris.isNotEmpty()) add(uris, intent.type?.startsWith("video/") == true)
    }

    private fun pick() {
        if (Jobs.running) return
        // Banyak format tidak punya tipe MIME, jadi disaring berdasarkan akhiran nama.
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(intent, 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != 1 || resultCode != RESULT_OK || data == null) return
        val clip = data.clipData
        val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri }
        else listOfNotNull(data.data)
        add(uris, videoTab)
    }

    private fun add(uris: List<Uri>, video: Boolean) {
        if (Jobs.running) return
        if (video != videoTab) {
            videoTab = video
            build()
        }
        thread {
            val items = uris.map { read(it, video) }
            runOnUiThread {
                val allowed = if (video) Formats.video else Formats.photo
                val (good, bad) = items.partition { it.extension in allowed }
                val list = Jobs.list(video)
                list.addAll(good.filter { new -> list.none { it.uri == new.uri } })
                if (bad.isNotEmpty()) {
                    val menu = if (video) "Video" else "Foto"
                    Toast.makeText(this, "${bad.size} file bukan format menu $menu", Toast.LENGTH_LONG).show()
                }
                Jobs.summary = ""
                adapter.notifyDataSetChanged()
            }
        }
    }

    private fun read(uri: Uri, video: Boolean): Item {
        var name = uri.lastPathSegment ?: "file"
        var size = 0L
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use {
                    if (it.moveToFirst()) {
                        name = it.getString(0) ?: name
                        size = it.getLong(1)
                    }
                }
        }
        if ('.' !in name) {
            val mime = contentResolver.getType(uri)
            android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { name = "$name.$it" }
        }
        return Item(uri, name, size, video)
    }

    private fun toggle() {
        if (Jobs.running) {
            Jobs.cancelled = true
            return
        }
        val items = Jobs.list(videoTab)
        if (items.isEmpty()) return pick()
        items.forEach { it.state = State.WAITING; it.message = ""; it.result = null }
        Jobs.queue = items.toList()
        Jobs.queueSettings = settings()
        startForegroundService(Intent(this, CompressService::class.java))
    }
}
