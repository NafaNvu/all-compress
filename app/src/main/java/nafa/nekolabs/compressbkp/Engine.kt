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
        val work = File(context.cacheDir, "work/${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val ext = item.extension.ifEmpty { "bin" }
            var input = File(work, "input.$ext")
            val source = context.contentResolver.openInputStream(item.uri) ?: error("file tidak bisa dibuka")
            source.use { src -> input.outputStream().use { src.copyTo(it) } }
            val original = input.length()
            // File .ai modern adalah PDF: render dulu dengan PdfRenderer bawaan Android.
            if (ext == "ai") input = renderPdf(input, File(work, "page.png"))
            val result = NativeEngine.compress(
                File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so").path,
                input.path, item.name, work.path, mode,
                settings.quality, settings.size, settings.imageFormat, listener,
            )
            if (!result.startsWith("OK:")) error(result.removePrefix("ERR:"))
            val originalFile = if (input.length() == original) input else File(work, "input.$ext")
            return block(originalFile, File(result.removePrefix("OK:")))
        } finally {
            work.deleteRecursively()
        }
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
