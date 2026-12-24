package nafa.nekolabs.compressbkp

/** Pilihan resolusi; `label` juga dipakai sebagai penanda pilihan aktif. */
data class Resolution(
    val label: String = "Asli",
    val kind: Int = ORIGINAL,
    val width: Int = 0,
    val height: Int = 0,
    val percent: Int = 100,
    val followOrientation: Boolean = false,
    val minSide: Int = 0,
    val kbps: Int = 0,
    val targetMb: Float = 0f,
    val forcedQuality: Int = 0,
    /** null = pakai pilihan "Cara menyesuaikan". */
    val forcedFit: Int? = null,
) {
    companion object {
        const val ORIGINAL = 0
        const val BOX = 1
        const val PERCENT = 2
        const val INSIDE = 0
        const val CROP = 1
        const val STRETCH = 2
    }
}

data class Settings(
    val quality: Int = 70,
    val imageFormat: Int = 1,
    val resolution: Resolution = Resolution(),
    val fit: Int = Resolution.INSIDE,
    val upscale: Boolean = false,
    /** Opsi lain (codec, audio, suntingan) dengan kunci yang sama seperti di mesin Rust. */
    val extra: Map<String, String> = emptyMap(),
) {
    fun get(key: String) = extra[key] ?: ""

    fun with(key: String, value: String) =
        copy(extra = if (value.isEmpty()) extra - key else extra + (key to value))

    /** Format "kunci=nilai;..." yang dibaca mesin Rust. */
    fun options(more: Map<String, String> = emptyMap()): String {
        val r = resolution
        val base = mapOf<String, Any>(
            "q" to if (r.forcedQuality > 0) r.forcedQuality else quality,
            "fmt" to imageFormat, "kind" to r.kind, "w" to r.width, "h" to r.height, "pct" to r.percent,
            "fit" to (r.forcedFit ?: fit), "up" to if (upscale) 1 else 0,
            "orient" to if (r.followOrientation) 1 else 0, "min" to r.minSide, "kbps" to r.kbps, "mb" to r.targetMb,
        )
        val all = base + extra.filter { (k, v) -> k != "wmtext" && v.isNotEmpty() } + more
        return all.entries.joinToString(";") { "${it.key}=${it.value}" }
    }

    fun save(): String {
        val r = resolution
        val fields = mapOf<String, Any>(
            "quality" to quality, "format" to imageFormat, "fit" to fit, "upscale" to upscale,
            "r.label" to r.label, "r.kind" to r.kind, "r.w" to r.width, "r.h" to r.height, "r.pct" to r.percent,
            "r.orient" to r.followOrientation, "r.min" to r.minSide, "r.kbps" to r.kbps, "r.mb" to r.targetMb,
            "r.q" to r.forcedQuality, "r.fit" to (r.forcedFit ?: -1),
        )
        val json = org.json.JSONObject()
        fields.forEach { (k, v) -> json.put(k, v.toString()) }
        extra.forEach { (k, v) -> json.put("x.$k", v) }
        return json.toString()
    }

    companion object {
        fun load(text: String?): Settings = runCatching {
            val j = org.json.JSONObject(text!!)
            fun int(k: String) = j.getString(k).toInt()
            val resolution = Resolution(
                j.getString("r.label"), int("r.kind"), int("r.w"), int("r.h"), int("r.pct"),
                j.getString("r.orient").toBoolean(), int("r.min"), int("r.kbps"), j.getString("r.mb").toFloat(),
                int("r.q"), int("r.fit").takeIf { it >= 0 },
            )
            val extra = j.keys().asSequence().filter { it.startsWith("x.") }
                .associate { it.removePrefix("x.") to j.getString(it) }
            Settings(int("quality"), int("format"), resolution, int("fit"), j.getString("upscale").toBoolean(), extra)
        }.getOrDefault(Settings())
    }
}

object Resolutions {
    private fun sizes(text: String, orient: Boolean, names: Map<String, String> = emptyMap()) =
        text.split(' ').map { size ->
            val (w, h) = size.split('x').map { it.toInt() }
            val name = names[size]?.let { "$it\n$size" } ?: size
            Resolution(name, Resolution.BOX, w, h, followOrientation = orient)
        }

    private val videoNames = mapOf(
        "256x144" to "144p", "426x240" to "240p", "640x360" to "360p", "854x480" to "480p", "960x540" to "540p",
        "1280x720" to "720p HD", "1366x768" to "768p", "1600x900" to "900p", "1920x1080" to "1080p Full HD",
        "2048x1080" to "2K", "2560x1440" to "QHD", "3440x1440" to "UWQHD", "3840x2160" to "4K UHD",
        "4096x2160" to "4K DCI", "5120x2880" to "5K", "7680x4320" to "8K UHD", "8192x4320" to "8K DCI",
    )

    private val videoList = sizes(
        "256x144 426x240 480x270 640x360 854x480 960x540 1024x576 1280x720 1366x768 1600x900 1920x1080 " +
            "2048x1080 2560x1080 2560x1440 2880x1620 3200x1800 3440x1440 3840x2160 4096x2160 5120x2160 " +
            "5120x2880 7680x4320 8192x4320",
        true, videoNames,
    )

    private val photoList = sizes(
        "320x240 640x480 800x600 1024x768 1280x960 1600x1200 1920x1440 2048x1536 2560x1920 3000x2000 " +
            "3264x2448 3840x2160 4000x3000 4032x3024 4608x3456 5184x3888 5472x3648 6000x4000 7952x5304",
        true,
    )

    private val ratios = linkedMapOf(
        "16:9" to "640x360 854x480 1280x720 1920x1080 2560x1440 3840x2160 7680x4320",
        "4:3" to "640x480 800x600 1024x768 1280x960 1600x1200 2048x1536",
        "1:1" to "256x256 512x512 720x720 1080x1080 1440x1440 2048x2048",
        "9:16" to "144x256 240x426 360x640 480x854 540x960 720x1280 1080x1920 1440x2560 2160x3840",
        "3:2" to "600x400 900x600 1200x800 1800x1200 2400x1600 3000x2000 6000x4000",
    )

    const val AUTO = "Auto"
    const val CUSTOM = "Custom"

    fun categories(video: Boolean) = listOf(AUTO, if (video) "Video" else "Foto") + ratios.keys + CUSTOM

    fun list(video: Boolean, category: String, screenWidth: Int, screenHeight: Int): List<Resolution> =
        when (category) {
            AUTO -> auto(video, screenWidth, screenHeight)
            "Video" -> videoList
            "Foto" -> photoList
            CUSTOM -> emptyList()
            // rasio tertentu: orientasi ikut pilihan, gambar dipotong agar rasionya tepat
            else -> sizes(ratios.getValue(category), false)
        }

    private fun auto(video: Boolean, screenWidth: Int, screenHeight: Int): List<Resolution> {
        val smart = if (video) Resolution("Auto Pintar", Resolution.BOX, 1920, 1080, followOrientation = true)
        else Resolution("Auto Pintar", Resolution.BOX, 2560, 2560)
        val base = listOf(
            smart.copy(forcedFit = Resolution.INSIDE),
            Resolution("Asli"),
            Resolution(
                "Pas layar HP", Resolution.BOX, screenWidth, screenHeight,
                followOrientation = true, forcedFit = Resolution.INSIDE,
            ),
            Resolution("Kualitas maksimal", forcedQuality = 95),
        )
        return if (!video) base else base + listOf(
            Resolution("Target ukuran…"),
            Resolution("Target bitrate…"),
        )
    }
}
