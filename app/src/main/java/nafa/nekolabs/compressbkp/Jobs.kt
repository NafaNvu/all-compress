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

data class Settings(val quality: Int = 70, val size: Int = 0, val imageFormat: Int = 1)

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
    @Volatile var summary = ""

    fun list(video: Boolean) = if (video) videos else photos
}
