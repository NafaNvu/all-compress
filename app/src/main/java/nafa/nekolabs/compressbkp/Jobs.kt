package nafa.nekolabs.compressbkp

import android.net.Uri

enum class State { WAITING, WORKING, DONE, FAILED }

class Item(val uri: Uri, val name: String, val size: Long, val isVideo: Boolean) {
    @Volatile var state = State.WAITING
    @Volatile var percent = 0
    @Volatile var message = ""
    @Volatile var result: Uri? = null
    @Volatile var resultMime = ""

    val extension: String
        get() = name.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() || it == '-' }
}

/** Status antrean yang dibagi antara Service dan Activity. */
object Jobs {
    val videos = mutableListOf<Item>()
    val photos = mutableListOf<Item>()
    var videoSettings = Settings()
    var photoSettings = Settings()
    var queue: List<Item> = emptyList()
    var queueSettings = Settings()
    @Volatile var running = false
    @Volatile var cancelled = false
    @Volatile var paused = false
    /** true = gabungkan semua video di antrean menjadi satu. */
    var merge = false
    @Volatile var summary = ""

    fun list(video: Boolean) = if (video) videos else photos
    fun settings(video: Boolean) = if (video) videoSettings else photoSettings
    fun setSettings(video: Boolean, value: Settings) {
        if (video) videoSettings = value else photoSettings = value
    }
}
