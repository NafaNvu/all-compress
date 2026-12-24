package nafa.nekolabs.compressbkp

/** Dipanggil dari Rust; kembalikan false untuk membatalkan. */
fun interface ProgressListener {
    fun onProgress(percent: Int): Boolean
}

object NativeEngine {
    const val IMAGE = 0
    const val VIDEO = 1
    const val PREVIEW_IMAGE = 2
    const val PREVIEW_VIDEO = 3

    init { System.loadLibrary("allcompress") }

    @JvmStatic
    external fun compress(
        ffmpeg: String, input: String, name: String, outputDir: String, mode: Int,
        quality: Int, maxSize: Int, imageFormat: Int, listener: ProgressListener,
    ): String
}
