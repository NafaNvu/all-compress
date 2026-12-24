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
    const val INFO = 4
    const val SAMPLE_VIDEO = 5
    const val MERGE = 6
    const val METRICS = 7
    const val METADATA = 8

    init { System.loadLibrary("allcompress") }

    /** Menjeda atau melanjutkan proses FFmpeg yang sedang jalan. */
    @JvmStatic
    external fun setPaused(paused: Boolean)

    @JvmStatic
    external fun compress(
        ffmpeg: String, input: String, name: String, outputDir: String, mode: Int,
        options: String, listener: ProgressListener,
    ): String
}
