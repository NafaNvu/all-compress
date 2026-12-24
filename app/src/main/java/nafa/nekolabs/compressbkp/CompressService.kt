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
            thread { runQueue() }
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String, percent: Int): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setColor(Ui.accent)
            .setContentTitle("All Compress")
            .setContentText(text)
            .setProgress(100, percent, false)
            .setOnlyAlertOnce(true)
            .build()

    private fun runQueue() {
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "allcompress:job")
        lock.acquire(6 * 60 * 60 * 1000L)
        val queue = Jobs.queue
        var done = 0
        var saved = 0L
        try {
            for ((index, item) in queue.withIndex()) {
                if (Jobs.cancelled) break
                Jobs.summary = "Memproses ${index + 1} dari ${queue.size}"
                item.state = State.WORKING
                item.percent = 0
                try {
                    saved += process(item)
                    item.state = State.DONE
                    done++
                } catch (e: Exception) {
                    item.state = State.FAILED
                    item.message = e.message ?: "gagal"
                }
            }
        } finally {
            Jobs.summary = (if (Jobs.cancelled) "Dibatalkan" else "Selesai: $done dari ${queue.size}") +
                if (saved > 0) " · hemat ${formatSize(saved)}" else ""
            Jobs.running = false
            if (lock.isHeld) lock.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Mengembalikan jumlah byte yang dihemat. */
    private fun process(item: Item): Long {
        val manager = getSystemService(NotificationManager::class.java)
        val mode = if (item.isVideo) NativeEngine.VIDEO else NativeEngine.IMAGE
        val listener = ProgressListener { percent ->
            if (percent != item.percent) {
                item.percent = percent
                manager.notify(1, notification(item.name, percent))
            }
            !Jobs.cancelled
        }
        return Engine.run(this, item, mode, Jobs.queueSettings, listener) { input, output ->
            val before = input.length()
            val after = output.length()
            // Video yang jadi lebih besar tidak disimpan; file asli sudah lebih baik.
            if (item.isVideo && after >= before) {
                item.message = "Sudah optimal, hasil tidak disimpan"
                0L
            } else {
                save(output, item.name.substringBeforeLast('.') + "_compressed." + output.extension, item)
                val change = if (before > 0) (after - before) * 100 / before else 0
                item.message = "${formatSize(before)} → ${formatSize(after)} (${if (change > 0) "+" else ""}$change%)"
                (before - after).coerceAtLeast(0)
            }
        }
    }

    private fun save(file: File, name: String, item: Item) {
        val (collection: Uri, folder, mime) = when (file.extension) {
            "mp4" -> Triple(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Movies", "video/mp4")
            "m4a" -> Triple(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "Music", "audio/mp4")
            "jpg" -> Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures", "image/jpeg")
            else -> Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures", "image/${file.extension}")
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/AllCompress")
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
        item.result = target
        item.resultMime = mime
    }

    private companion object {
        const val CHANNEL = "compress"
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes / 1073741824.0)
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / 1048576.0)
    else -> "${bytes / 1024} KB"
}
