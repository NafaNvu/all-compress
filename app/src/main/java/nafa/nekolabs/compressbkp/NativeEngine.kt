package nafa.nekolabs.compressbkp

/** Dipanggil dari Rust; kembalikan false untuk membatalkan. */
fun interface ProgressListener {
    fun onProgress(percent: Int): Boolean
}

object NativeEngine {
    init { System.loadLibrary("allcompress") }

    @JvmStatic
    external fun compress(
        ffmpeg: String, input: String, outputDir: String, isVideo: Boolean,
        quality: Int, maxSize: Int, imageFormat: Int, listener: ProgressListener,
    ): String
}
