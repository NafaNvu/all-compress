package nafa.nekolabs.compressbkp

import android.net.Uri

data class Settings(val quality: Int, val videoSize: Int, val imageSize: Int, val imageFormat: Int)

/** Status antrean yang dibagi antara Service dan Activity. */
object Jobs {
    var files: List<Uri> = emptyList()
    var settings = Settings(70, 0, 0, 1)
    @Volatile var running = false
    @Volatile var cancelled = false
    @Volatile var percent = 0
    @Volatile var status = ""
    @Volatile var log = ""
}
