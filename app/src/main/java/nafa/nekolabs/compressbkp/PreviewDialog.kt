package nafa.nekolabs.compressbkp

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.VideoView
import nafa.nekolabs.compressbkp.Ui.button
import nafa.nekolabs.compressbkp.Ui.column
import nafa.nekolabs.compressbkp.Ui.dp
import nafa.nekolabs.compressbkp.Ui.label
import nafa.nekolabs.compressbkp.Ui.lightBars
import nafa.nekolabs.compressbkp.Ui.round
import nafa.nekolabs.compressbkp.Ui.row
import kotlin.concurrent.thread

/** Preview layar penuh: file asli dan hasil kompres. */
fun Activity.showPreview(item: Item) {
    val dialog = Dialog(this, Ui.theme)
    val root = column().apply { setBackgroundColor(Ui.background); setPadding(dp(16), dp(32), dp(16), dp(16)) }
    val stage = FrameLayout(this)
    val note = label("", 13f, Ui.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)) }

    fun show(uri: Uri, isResult: Boolean) {
        stage.removeAllViews()
        note.text = if (isResult) "Hasil · ${item.message}" else "Asli · ${formatSize(item.size)}"
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        fun still() {
            stage.removeAllViews()
            stage.addView(image)
            val bitmap = Thumbs.get(this, item) { image.setImageBitmap(Thumbs.get(this, item) {}) }
            image.setImageBitmap(bitmap)
        }
        val playable = if (isResult) item.resultMime.startsWith("video/") || item.resultMime.startsWith("audio/") else item.isVideo
        if (playable) {
            val video = VideoView(this)
            stage.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            video.setMediaController(MediaController(this).apply { setAnchorView(video) })
            video.loopFirstSeconds()
            // Format yang tidak bisa diputar Android ditampilkan sebagai gambar.
            video.setOnErrorListener { _, _, _ ->
                still()
                note.text = "${note.text}\nFormat ini tidak bisa diputar Android, hanya preview gambar"
                true
            }
            video.setVideoURI(uri)
        } else {
            stage.addView(image)
            thread {
                val drawable = runCatching {
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                        val longest = maxOf(info.size.width, info.size.height)
                        if (longest > 2048) d.setTargetSampleSize(longest / 2048 + 1)
                    }
                }.getOrNull()
                runOnUiThread {
                    if (drawable == null) {
                        if (!isResult) still()
                    } else {
                        image.setImageDrawable(drawable)
                        (drawable as? Animatable)?.start()
                    }
                }
            }
        }
    }

    root.addView(label(item.name, 16f, bold = true).apply { maxLines = 2 })
    root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
    root.addView(note)
    val buttons = row()
    fun addButton(name: String, onClick: () -> Unit) = buttons.addView(
        button(name, round(Ui.chip), onClick),
        LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), 0, dp(4), 0) },
    )
    item.result?.let { result ->
        addButton("Asli") { show(item.uri, false) }
        addButton("Hasil") { show(result, true) }
        addButton("Info") { showInfo(item) }
        addButton("Bagikan") {
            val send = Intent(Intent.ACTION_SEND).setType(item.resultMime)
                .putExtra(Intent.EXTRA_STREAM, result)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Bagikan hasil"))
        }
    }
    addButton("Tutup") { dialog.dismiss() }
    root.addView(buttons)
    dialog.setContentView(root)
    dialog.window?.lightBars()
    dialog.show()
    val result = item.result
    if (result != null) show(result, true) else show(item.uri, false)
}
