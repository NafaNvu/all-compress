package nafa.nekolabs.compressbkp

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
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
import android.widget.TextView
import android.widget.Toast
import nafa.nekolabs.compressbkp.Ui.button
import nafa.nekolabs.compressbkp.Ui.clickableBackground
import nafa.nekolabs.compressbkp.Ui.column
import nafa.nekolabs.compressbkp.Ui.dp
import nafa.nekolabs.compressbkp.Ui.gradient
import nafa.nekolabs.compressbkp.Ui.label
import nafa.nekolabs.compressbkp.Ui.lightBars
import nafa.nekolabs.compressbkp.Ui.round
import nafa.nekolabs.compressbkp.Ui.row
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var videoTab = true
    private lateinit var list: ListView
    private lateinit var header: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var start: TextView
    private lateinit var pause: TextView
    private var filter = 0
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
            pause.visibility = if (Jobs.running) View.VISIBLE else View.GONE
            pause.text = if (Jobs.paused) "Lanjutkan" else "Jeda"
            start.text = when {
                Jobs.running -> "Batalkan"
                Jobs.list(videoTab).isEmpty() -> if (videoTab) "Pilih video" else "Pilih foto"
                else -> "Kompres ${Jobs.list(videoTab).size} ${if (videoTab) "video" else "foto"}"
            }
            handler.postDelayed(this, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.load(this)
        setTheme(Ui.theme)
        super.onCreate(savedInstanceState)
        videoTab = savedInstanceState?.getBoolean("video") ?: true
        // bersihkan sisa file sementara
        if (!Jobs.running) java.io.File(cacheDir, "work").deleteRecursively()
        window.lightBars()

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
        pause = button("Jeda", round(Ui.chip)) {
            Jobs.paused = !Jobs.paused
            NativeEngine.setPaused(Jobs.paused)
        }
        val controls = row().apply { setPadding(dp(16), dp(10), dp(16), dp(10)) }
        controls.addView(pause, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        controls.addView(start, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(controls)
        tabs = row().apply { setBackgroundColor(Ui.card); setPadding(dp(8), dp(8), dp(8), dp(8)) }
        root.addView(tabs)
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        build()
        if (savedInstanceState == null) receive(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("video", videoTab)
    }

    private fun visible(): List<Item> = Jobs.list(videoTab).filter {
        when (filter) {
            1 -> it.state == State.WAITING
            2 -> it.state == State.DONE
            3 -> it.state == State.FAILED
            else -> true
        }
    }

    private fun moreMenu() {
        if (Jobs.running) return
        val sheet = Sheet(this, "Lainnya")
        if (videoTab) sheet.option("Gabungkan video", "Jadikan semua video di daftar jadi satu") { mergeVideos() }
        sheet.option("Urutkan / saring daftar", "Nama, ukuran, jenis, atau status") { sortAndFilter() }
        sheet.option("Kosongkan daftar", "File asli tidak dihapus") {
            Jobs.list(videoTab).clear()
            Jobs.summary = ""
            build()
        }
        sheet.show()
    }

    private fun sortAndFilter() {
        val sheet = Sheet(this, "Urutkan / saring")
        sheet.heading("Urutkan")
        sheet.chips(listOf("0" to "Nama", "1" to "Terbesar", "2" to "Jenis file"), "") {
            val list = Jobs.list(videoTab)
            if (!Jobs.running) when (it) {
                "0" -> list.sortBy { item -> item.name.lowercase() }
                "1" -> list.sortByDescending { item -> item.size }
                else -> list.sortBy { item -> item.extension }
            }
            adapter.notifyDataSetChanged()
        }
        sheet.heading("Tampilkan")
        sheet.chips(listOf("0" to "Semua", "1" to "Menunggu", "2" to "Selesai", "3" to "Gagal"), filter.toString()) {
            filter = it.toInt()
            adapter.notifyDataSetChanged()
        }
        sheet.primary("Selesai") {}
        sheet.show()
    }

    private fun mergeVideos() {
        if (Jobs.running) return
        if (Jobs.videos.size < 2) {
            Toast.makeText(this, "Tambahkan minimal 2 video", Toast.LENGTH_SHORT).show()
            return
        }
        launch(true)
    }

    private fun launch(merge: Boolean) {
        val items = Jobs.list(videoTab)
        items.forEach { it.state = State.WAITING; it.message = ""; it.result = null }
        filter = 0
        Jobs.merge = merge
        Jobs.queue = items.toList()
        Jobs.queueSettings = Jobs.settings(videoTab)
        startForegroundService(Intent(this, CompressService::class.java))
    }

    private fun pickFolder() {
        if (!Jobs.running) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 4)
    }

    /** Semua file dengan format yang cocok di dalam folder (tanpa subfolder). */
    private fun addFolder(tree: Uri) {
        val video = videoTab
        thread {
            val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
            )
            val uris = mutableListOf<Uri>()
            val allowed = if (video) Formats.video else Formats.photo
            runCatching {
                contentResolver.query(children, arrayOf("document_id", "_display_name"), null, null, null)?.use {
                    while (it.moveToNext()) {
                        if (it.getString(1).substringAfterLast('.', "").lowercase() in allowed) {
                            uris.add(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)))
                        }
                    }
                }
            }
            runOnUiThread { add(uris, video) }
        }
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

    private fun describe(): String {
        val s = Jobs.settings(videoTab)
        val quality = s.resolution.forcedQuality.takeIf { it > 0 } ?: s.quality
        val parts = mutableListOf(
            when {
                quality <= 55 -> "Kecil"
                quality >= 85 -> "Tajam"
                else -> "Seimbang"
            },
        )
        val target = s.get("mb").toFloatOrNull() ?: s.resolution.targetMb
        parts += when {
            target > 0f -> "target ${s.get("mb").ifEmpty { target.toString() }} MB"
            s.resolution.label == "Asli" -> "resolusi asli"
            s.resolution.label == "Auto Pintar" -> "resolusi otomatis"
            else -> s.resolution.label.substringBefore('\n')
        }
        if (!videoTab) parts += IMAGE_FORMATS.firstOrNull { it.first == s.imageFormat.toString() }?.second ?: ""
        return parts.joinToString(" · ")
    }

    private fun edit(item: Item?) {
        if (Jobs.running) return
        showEditor(videoTab, item) { build() }
    }

    /** Membangun ulang header dan tab sesuai menu aktif. */
    private fun build() {
        header.removeAllViews()
        header.setPadding(0, dp(20), 0, dp(8))
        val top = row()
        top.addView(
            ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(12) },
        )
        val titles = column()
        titles.addView(label(if (videoTab) "Kompres Video" else "Kompres Foto", 24f, Ui.accent, true))
        titles.addView(label("All Compress · diproses di HP", 13f, Ui.muted))
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button("⚙", round(Ui.chip)) { showSettings { recreate() } })
        header.addView(top)

        val empty = Jobs.list(videoTab).isEmpty()
        header.addView(card("Pengaturan hasil", describe()) { edit(Jobs.list(videoTab).firstOrNull()) })

        if (empty) {
            val word = if (videoTab) "video" else "foto"
            header.addView(
                label("Belum ada $word.\nKetuk \"Pilih $word\" di bawah untuk mulai.", 15f, Ui.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(56), dp(16), dp(16))
                },
                LinearLayout.LayoutParams(-1, -2),
            )
        } else {
            val actions = row().apply { setPadding(0, dp(12), 0, dp(4)) }
            actions.addView(button("+ Tambah", round(Ui.chip)) { pick() }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(
                button("⋯ Lainnya", round(Ui.card)) { moreMenu() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) },
            )
            header.addView(actions)
        }

        tabs.removeAllViews()
        for ((name, isVideo) in listOf("▶  Video" to true, "▣  Foto" to false)) {
            val active = isVideo == videoTab
            val tab = label(name, 15f, if (active) Ui.onAccent else Ui.muted, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
                clickableBackground(if (active) gradient() else round(Ui.card))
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
        override fun getCount() = visible().size
        override fun getItem(position: Int) = visible()[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = getItem(position)
            val context = this@MainActivity
            val outer = column().apply { setPadding(0, dp(5), 0, dp(5)) }
            val card = column().apply {
                setPadding(dp(10), dp(10), dp(10), dp(10))
                clickableBackground(round(Ui.card))
                setOnClickListener { if (item.result != null) showPreview(item) else edit(item) }
                setOnLongClickListener { showInfo(item); true }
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
                State.WAITING -> "Ketuk untuk atur & preview" to Ui.muted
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
                        if (Jobs.list(videoTab).isEmpty()) build() else notifyDataSetChanged()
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
        val word = if (videoTab) "video" else "foto"
        val sheet = Sheet(this, "Ambil $word dari mana?")
        sheet.option("Galeri", "Pilih dari $word di galeri HP") { pickGallery() }
        sheet.option("File Manager", "Cari di folder, kartu SD, atau Drive") { pickFiles() }
        sheet.option("Satu folder sekaligus", "Semua $word di dalam folder") { pickFolder() }
        sheet.show()
    }

    private fun pickGallery() {
        val type = if (videoTab) "video/*" else "image/*"
        val intent = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES)
                .setType(type)
                .putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
        } else {
            val uri = if (videoTab) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            Intent(Intent.ACTION_PICK, uri).setType(type).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching { startActivityForResult(intent, 1) }.onFailure {
            Toast.makeText(this, "Galeri tidak tersedia, pakai File Manager", Toast.LENGTH_SHORT).show()
            pickFiles()
        }
    }

    private fun pickFiles() {
        // Banyak format tidak punya tipe MIME, jadi disaring berdasarkan akhiran nama.
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(intent, 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK || data == null) return
        val tree = data.data
        if (requestCode == REQUEST_OUTPUT_FOLDER && tree != null) {
            contentResolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            Prefs.put("output", tree.toString())
            showSettings { recreate() }
        }
        if (requestCode == 4 && tree != null) addFolder(tree)
        if (requestCode != 1) return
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
                build()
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
            Jobs.paused = false
            NativeEngine.setPaused(false)
            return
        }
        if (Jobs.list(videoTab).isEmpty()) return pick()
        launch(false)
    }
}
