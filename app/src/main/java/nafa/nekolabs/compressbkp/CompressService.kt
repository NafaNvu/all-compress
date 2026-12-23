package nafa.nekolabs.compressbkp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import kotlin.concurrent.thread

class CompressService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Kompresi", NotificationManager.IMPORTANCE_LOW),
        )
        startForeground(1, notification("Menyiapkan…", 0))
        if (!Jobs.running) {
            Jobs.running = true
            Jobs.cancelled = false
            Jobs.log = ""
            thread { runQueue() }
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String, percent: Int): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("All Compress")
            .setContentText(text)
            .setProgress(100, percent, false)
            .setOnlyAlertOnce(true)
            .build()

    private fun runQueue() {
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "allcompress:job")
        lock.acquire(6 * 60 * 60 * 1000L)
        val files = Jobs.files
        var done = 0
        try {
            for ((index, uri) in files.withIndex()) {
                if (Jobs.cancelled) break
                val name = displayName(uri)
                Jobs.percent = 0
                Jobs.status = "${index + 1}/${files.size}: $name"
                val line = try {
                    process(uri, name).also { done++ }
                } catch (e: Exception) {
                    "✗ $name: ${e.message}"
                }
                Jobs.log += line + "\n"
            }
        } finally {
            Jobs.status = if (Jobs.cancelled) "Dibatalkan" else "Selesai: $done dari ${files.size} berhasil"
            Jobs.running = false
            if (lock.isHeld) lock.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun process(uri: Uri, name: String): String {
        val work = File(cacheDir, "work").apply { deleteRecursively(); mkdirs() }
        try {
            val mime = contentResolver.getType(uri) ?: ""
            // Nama sementara yang aman; ekstensi membantu mengenali GIF/WebP animasi.
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                ?: name.substringAfterLast('.', "bin").filter { it.isLetterOrDigit() }
            val isVideo = mime.startsWith("video/") || ext.lowercase() in VIDEO_EXTENSIONS
            val input = File(work, "input.$ext")
            contentResolver.openInputStream(uri)!!.use { src ->
                input.outputStream().use { src.copyTo(it) }
            }
            val s = Jobs.settings
            val manager = getSystemService(NotificationManager::class.java)
            val result = NativeEngine.compress(
                File(applicationInfo.nativeLibraryDir, "libffmpeg.so").path,
                input.path, work.path, isVideo, s.quality,
                if (isVideo) s.videoSize else s.imageSize, s.imageFormat,
            ) { percent ->
                if (percent != Jobs.percent) {
                    Jobs.percent = percent
                    manager.notify(1, notification(name, percent))
                }
                !Jobs.cancelled
            }
            if (!result.startsWith("OK:")) error(result.removePrefix("ERR:"))
            val output = File(result.removePrefix("OK:"))
            val before = input.length()
            val after = output.length()
            // Video yang jadi lebih besar tidak disimpan; file asli sudah lebih baik.
            if (isVideo && after >= before) {
                return "• $name: sudah optimal, hasil tidak disimpan"
            }
            save(output, name.substringBeforeLast('.') + "_compressed." + output.extension, isVideo)
            val change = if (before > 0) (after - before) * 100 / before else 0
            return "✓ $name: ${size(before)} → ${size(after)} (${if (change > 0) "+" else ""}$change%)"
        } finally {
            work.deleteRecursively()
        }
    }

    private fun save(file: File, name: String, isVideo: Boolean) {
        val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val mime = when (file.extension) {
            "mp4" -> "video/mp4"
            "jpg" -> "image/jpeg"
            else -> "image/${file.extension}"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (isVideo) "Movies/AllCompress" else "Pictures/AllCompress")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val target = contentResolver.insert(collection, values) ?: error("gagal membuat file hasil")
        try {
            contentResolver.openOutputStream(target)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            contentResolver.update(target, values, null, null)
        } catch (e: Exception) {
            contentResolver.delete(target, null, null)
            throw e
        }
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: "file"

    private fun size(bytes: Long) =
        if (bytes >= 1 shl 20) "%.1f MB".format(bytes / 1048576.0) else "${bytes / 1024} KB"

    private companion object {
        const val CHANNEL = "compress"
        val VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "avi", "mov", "webm", "flv", "wmv", "3gp", "ts", "m2ts", "mts", "mpg", "mpeg", "vob", "m4v", "ogv",
        )
    }
}
