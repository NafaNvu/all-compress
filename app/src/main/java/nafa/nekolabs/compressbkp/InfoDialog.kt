package nafa.nekolabs.compressbkp

import android.app.Activity
import android.app.AlertDialog
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.ScrollView
import nafa.nekolabs.compressbkp.Ui.dp
import nafa.nekolabs.compressbkp.Ui.label
import java.io.File
import kotlin.concurrent.thread

/** Perbandingan informasi media asli dan hasil, plus PSNR/SSIM. */
fun Activity.showInfo(item: Item) {
    val view = label("Membaca informasi…", 13f).apply {
        setPadding(dp(20), dp(12), dp(20), dp(12))
        setTextIsSelectable(true)
    }
    AlertDialog.Builder(this).setTitle("Info media").setView(ScrollView(this).apply { addView(view) })
        .setPositiveButton("Tutup", null).show()
    val app = applicationContext
    thread {
        val text = runCatching { describe(app, item) }.getOrElse { "Gagal membaca: ${it.message}" }
        runOnUiThread { view.text = text }
    }
}

private fun describe(context: android.content.Context, item: Item): String {
    val work = Engine.workDir(context)
    try {
        val input = Engine.copy(context, item, work)
        fun dimensions(file: File): String {
            var size = ""
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, header, _ ->
                    size = "${header.size.width}×${header.size.height}"
                    d.setTargetSize(1, 1)
                }
            }
            return size
        }
        fun metadata(target: Item, file: File) = runCatching {
            Engine.call(context, target, file, work, NativeEngine.METADATA, Settings(), { true })
        }.getOrDefault("")

        val out = StringBuilder()
        out.append("ASLI · ${formatSize(input.length())}\n")
        if (!item.isVideo) out.append(dimensions(input)).append('\n')
        out.append(metadata(item, input)).append("\n\n")

        val uri: Uri = item.result ?: return out.toString()
        var name = "hasil"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0)
        }
        val result = Item(uri, name, 0, item.isVideo)
        val dir = File(work, "result").apply { mkdirs() }
        val output = Engine.copy(context, result, dir)
        val change = if (input.length() > 0) (output.length() - input.length()) * 100 / input.length() else 0
        out.append("HASIL · ${formatSize(output.length())} ($change%)\n")
        out.append("Hemat: ${formatSize((input.length() - output.length()).coerceAtLeast(0))}\n")
        if (!item.isVideo) out.append(dimensions(output)).append('\n')
        out.append(metadata(result, output)).append("\n\n")
        val metrics = runCatching {
            val (psnr, ssim) = Engine.call(
                context, item, input, work, NativeEngine.METRICS, Settings(), { true }, mapOf("result" to output.path),
            ).split(',')
            "PSNR: $psnr dB\nSSIM: $ssim"
        }.getOrDefault("PSNR/SSIM tidak tersedia untuk format ini")
        out.append(metrics)
        if (item.isVideo) out.append("\n(3 detik pertama; tidak akurat kalau video dipotong atau diputar)")
        return out.toString()
    } finally {
        work.deleteRecursively()
    }
}
