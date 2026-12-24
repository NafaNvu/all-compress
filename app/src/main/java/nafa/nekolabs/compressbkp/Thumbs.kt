package nafa.nekolabs.compressbkp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import java.util.concurrent.Executors

/** Gambar preview: cara bawaan Android dulu, mesin sendiri untuk format lain. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pending = mutableSetOf<String>()
    private val failed = mutableSetOf<String>()
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun get(context: Context, item: Item, onReady: () -> Unit): Bitmap? {
        val key = item.uri.toString()
        cache.get(key)?.let { return it }
        if (key in failed || !pending.add(key)) return null
        val app = context.applicationContext
        pool.execute {
            val bitmap = runCatching { load(app, item) }.getOrNull()
            main.post {
                pending.remove(key)
                if (bitmap == null) failed.add(key) else cache.put(key, bitmap)
                onReady()
            }
        }
        return null
    }

    private fun load(context: Context, item: Item): Bitmap? {
        runCatching { context.contentResolver.loadThumbnail(item.uri, Size(720, 720), null) }
            .getOrNull()?.let { return it }
        if (!item.isVideo) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, item.uri)) { d, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > 720) d.setTargetSampleSize(longest / 720)
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()?.let { return it }
        }
        // Menyalin file besar hanya untuk preview terlalu mahal.
        if (item.size > 300L shl 20) return null
        val mode = if (item.isVideo) NativeEngine.PREVIEW_VIDEO else NativeEngine.PREVIEW_IMAGE
        return Engine.run(context, item, mode, Settings(), { true }) { _, out -> BitmapFactory.decodeFile(out.path) }
    }
}
