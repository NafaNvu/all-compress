package nafa.nekolabs.compressbkp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import java.io.File
import kotlin.concurrent.thread

class CompressService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Kompresi", NotificationManager.IMPORTANCE_LOW),
        )
        startForeground(1, notification("Menyiapkan…", 0))
        if (!Jobs.running) {
            Jobs.running = true
            Jobs.cancelled = false
            Jobs.paused = false
            NativeEngine.setPaused(false)
            thread { runQueue() }
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String, percent: Int): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setColor(0xFF172B60.toInt())
            .setContentTitle("All Compress")
            .setContentText(text)
            .setProgress(100, percent, false)
            .setOnlyAlertOnce(true)
            .build()

    /** Alasan jeda otomatis (HP panas / baterai lemah), atau null. */
    private fun hold(): String? {
        if (Prefs.flag("thermal", true) &&
            getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        ) return "Dijeda: HP terlalu panas"
        if (Prefs.flag("battery")) {
            val battery = getSystemService(BatteryManager::class.java)
            val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (level <= 15 && !battery.isCharging) return "Dijeda: baterai $level%"
        }
        return null
    }

    private var lastCheck = 0L

    private fun checkPause() {
        val now = System.currentTimeMillis()
        if (now - lastCheck < 1000) return
        lastCheck = now
        val reason = hold()
        NativeEngine.setPaused(!Jobs.cancelled && (Jobs.paused || reason != null))
        if (reason != null) Jobs.summary = reason
    }

    private fun waitIfPaused() {
        while (!Jobs.cancelled && (Jobs.paused || hold() != null)) Thread.sleep(500)
        NativeEngine.setPaused(false)
    }

    private fun listener(item: Item): ProgressListener {
        val manager = getSystemService(NotificationManager::class.java)
        return ProgressListener { percent ->
            checkPause()
            if (percent != item.percent) {
                item.percent = percent
                manager.notify(1, notification(item.name, percent))
            }
            !Jobs.cancelled
        }
    }

    private fun runQueue() {
        // prioritas rendah diwariskan ke proses FFmpeg
        if (Prefs.flag("lowpriority")) {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        }
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "allcompress:job")
        lock.acquire(6 * 60 * 60 * 1000L)
        val queue = Jobs.queue
        var done = 0
        var saved = 0L
        try {
            if (Jobs.merge) {
                done = merge(queue)
                return
            }
            for ((index, item) in queue.withIndex()) {
                waitIfPaused()
                if (Jobs.cancelled) break
                Jobs.summary = "Memproses ${index + 1} dari ${queue.size}"
                item.state = State.WORKING
                item.percent = 0
                try {
                    saved += try {
                        process(item, index + 1)
                    } catch (e: Exception) {
                        // pemulihan error: coba sekali lagi
                        if (Jobs.cancelled || !Prefs.flag("retry", true)) throw e
                        process(item, index + 1)
                    }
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
            Jobs.paused = false
            NativeEngine.setPaused(false)
            if (lock.isHeld) lock.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Mengembalikan jumlah byte yang dihemat. */
    private fun process(item: Item, number: Int): Long {
        val base = Output.baseName(item, number)
        if (Prefs.flag("skip") && Output.exists(this, base)) {
            item.message = "Dilewati: hasil sudah ada"
            return 0
        }
        val mode = if (item.isVideo) NativeEngine.VIDEO else NativeEngine.IMAGE
        return Engine.run(this, item, mode, Jobs.queueSettings, listener(item)) { input, output ->
            val before = input.length()
            val after = output.length()
            val s = Jobs.queueSettings
            // Video yang jadi lebih besar hanya disimpan kalau pengguna mengubah sesuatu selain kompresi.
            if (item.isVideo && after >= before && s.extra.isEmpty()) {
                item.message = "Sudah optimal, hasil tidak disimpan"
                0L
            } else {
                Output.save(this, output, base, item)
                val change = if (before > 0) (after - before) * 100 / before else 0
                item.message = "${formatSize(before)} → ${formatSize(after)} (${if (change > 0) "+" else ""}$change%)"
                (before - after).coerceAtLeast(0)
            }
        }
    }

    private fun merge(queue: List<Item>): Int {
        val first = queue.first()
        val work = Engine.workDir(this)
        queue.forEach { it.state = State.WORKING; it.percent = 0 }
        Jobs.summary = "Menggabungkan ${queue.size} video"
        try {
            val inputs = queue.mapIndexed { i, item -> Engine.copy(this, item, File(work, "$i").apply { mkdirs() }) }
            val result = Engine.call(
                this, first, inputs.first(), work, NativeEngine.MERGE, Jobs.queueSettings, listener(first),
                mapOf("more" to inputs.drop(1).joinToString("|") { it.path }),
            )
            Output.save(this, File(result), Output.baseName(first, 1) + "_gabungan", first)
            queue.forEach { it.state = State.DONE; it.message = "Digabung" }
            first.message = "Hasil gabungan · ${formatSize(File(result).length())}"
            return queue.size
        } catch (e: Exception) {
            queue.forEach { it.state = State.FAILED; it.message = e.message ?: "gagal" }
            return 0
        } finally {
            work.deleteRecursively()
        }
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
