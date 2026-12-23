package nafa.nekolabs.compressbkp

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var picked: TextView
    private lateinit var qualityLabel: TextView
    private lateinit var quality: SeekBar
    private lateinit var videoSize: Spinner
    private lateinit var imageSize: Spinner
    private lateinit var format: Spinner
    private lateinit var start: Button
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var log: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val videoSizes = intArrayOf(0, 1080, 720, 480)
    private val imageSizes = intArrayOf(0, 4096, 2048, 1280)

    private val refresh = object : Runnable {
        override fun run() {
            progress.progress = Jobs.percent
            progress.visibility = if (Jobs.running) View.VISIBLE else View.GONE
            status.text = Jobs.status
            log.text = Jobs.log
            start.text = if (Jobs.running) "Batalkan" else "Kompres"
            handler.postDelayed(this, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        fun <T : View> add(view: T): T = view.also { column.addView(it) }
        fun label(text: String) = add(TextView(this).apply { this.text = text; setPadding(0, pad / 2, 0, 0) })
        fun spinner(vararg items: String) = add(Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        })

        label("All Compress").textSize = 26f
        add(Button(this).apply { text = "Pilih foto / video"; setOnClickListener { pick() } })
        picked = label("")
        qualityLabel = label("")
        quality = add(SeekBar(this).apply { max = 99; this.progress = 69 })
        quality.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                qualityLabel.text = "Kualitas: ${value + 1}"
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })
        qualityLabel.text = "Kualitas: 70"
        label("Resolusi video")
        videoSize = spinner("Asli", "1080p", "720p", "480p")
        label("Ukuran foto (sisi terpanjang)")
        imageSize = spinner("Asli", "4096 px", "2048 px", "1280 px")
        label("Format foto")
        format = spinner("JPEG", "WebP", "AVIF")
        format.setSelection(1)
        start = add(Button(this).apply { setOnClickListener { toggle() } })
        progress = add(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal))
        status = label("")
        log = label("")
        setContentView(ScrollView(this).apply { addView(column) })

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        if (savedInstanceState == null) receive(intent)
        showCount()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
        showCount()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    /** File yang dikirim lewat menu "Bagikan". */
    @Suppress("DEPRECATION")
    private fun receive(intent: Intent) {
        if (Jobs.running) return
        val shared: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList<Uri>()
            else -> return
        }
        Jobs.files = shared
    }

    private fun pick() {
        if (Jobs.running) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(intent, 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != 1 || resultCode != RESULT_OK || data == null) return
        val clip = data.clipData
        Jobs.files = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri }
        else listOfNotNull(data.data)
        showCount()
    }

    private fun showCount() {
        picked.text = if (Jobs.files.isEmpty()) "Belum ada file" else "${Jobs.files.size} file dipilih"
    }

    private fun toggle() {
        if (Jobs.running) {
            Jobs.cancelled = true
            return
        }
        if (Jobs.files.isEmpty()) return pick()
        Jobs.settings = Settings(
            quality.progress + 1,
            videoSizes[videoSize.selectedItemPosition],
            imageSizes[imageSize.selectedItemPosition],
            format.selectedItemPosition,
        )
        startForegroundService(Intent(this, CompressService::class.java))
    }
}
