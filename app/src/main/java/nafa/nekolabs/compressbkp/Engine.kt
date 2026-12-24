package nafa.nekolabs.compressbkp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.UUID

/** Menyalin file ke cache lalu menjalankan mesin Rust. */
object Engine {
    /** `block` menerima file masukan dan hasil; folder kerja dihapus sesudahnya. */
    fun <T> run(
        context: Context, item: Item, mode: Int, settings: Settings,
        listener: ProgressListener, block: (input: File, output: File) -> T,
    ): T {
        val work = workDir(context)
        try {
            val input = copy(context, item, work)
            val output = call(context, item, prepare(item, input, work), work, mode, settings, listener)
            return block(input, File(output))
        } finally {
            work.deleteRecursively()
        }
    }

    fun workDir(context: Context) = File(context.cacheDir, "work/${UUID.randomUUID()}").apply { mkdirs() }

    fun copy(context: Context, item: Item, dir: File): File {
        val input = File(dir, "input.${item.extension.ifEmpty { "bin" }}")
        val source = context.contentResolver.openInputStream(item.uri) ?: error("file tidak bisa dibuka")
        source.use { src -> input.outputStream().use { src.copyTo(it) } }
        return input
    }

    /** File .ai modern adalah PDF: render dulu dengan PdfRenderer bawaan Android. */
    fun prepare(item: Item, input: File, work: File): File =
        if (item.extension == "ai") renderPdf(input, File(work, "page.png")) else input

    fun call(
        context: Context, item: Item, input: File, work: File, mode: Int, settings: Settings,
        listener: ProgressListener, more: Map<String, String> = emptyMap(),
    ): String {
        val extra = more.toMutableMap()
        Prefs.init(context)
        if (Prefs.int("threads") > 0) extra["threads"] = Prefs.int("threads").toString()
        if (Prefs.flag("hwdec")) extra["hwdec"] = "1"
        if (Prefs.flag("lowram")) extra["lowram"] = "1"
        if (Prefs.flag("powersave")) {
            extra["threads"] = "2"
            extra["speed"] = "cepat"
        }
        val mark = settings.get("wmtext")
        if (mark.isNotBlank()) extra["wm"] = watermark(mark, work).path
        val result = NativeEngine.compress(
            File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so").path,
            input.path, item.name, work.path, mode, settings.options(extra), listener,
        )
        if (!result.startsWith("OK:")) error(result.removePrefix("ERR:"))
        return result.removePrefix("OK:")
    }

    /** Teks watermark dirender Android (mendukung semua huruf), lalu ditempel oleh mesin. */
    private fun watermark(text: String, dir: File): File {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 96f
            isFakeBoldText = true
            setShadowLayer(6f, 3f, 3f, Color.argb(200, 0, 0, 0))
        }
        val width = (paint.measureText(text).toInt() + 24).coerceIn(32, 4096)
        val bitmap = Bitmap.createBitmap(width, 130, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bitmap).drawText(text, 12f, 98f, paint)
        val file = File(dir, "wm.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun renderPdf(pdf: File, png: File): File {
        val fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
        fd.use {
            val renderer = try {
                PdfRenderer(fd)
            } catch (e: Exception) {
                error("AI ini tidak menyimpan data PDF")
            }
            renderer.use {
                it.openPage(0).use { page ->
                    val scale = 2048f / maxOf(page.width, page.height)
                    val bitmap = Bitmap.createBitmap(
                        (page.width * scale).toInt().coerceAtLeast(1),
                        (page.height * scale).toInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888,
                    )
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    png.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                }
            }
        }
        return png
    }
}
