package io.github.currencortex.music.data.qqmusic

/**
 * Clear stream filenames issued by QQ Music. A quality may have several compatible
 * encodings. For example, the app requests different containers for the HQ tier.
 */
internal enum class QqMusicStreamQuality(
    val level: String,
    val prefix: String,
    val format: String,
    val nominalBitrate: Long = 0,
) {
    MASTER("qq_master", "AI00", "flac"),
    STUDIO("qq_studio", "Q000", "flac"),
    SURROUND_51("qq_surround", "Q001", "flac"),
    SURROUND_714("qq_surround", "Q003", "ogg"),
    SURROUND_916("qq_surround", "Q005", "ogg"),
    DOLBY("dolby", "D008", "mp4"),
    DOLBY_COMPAT("dolby", "D004", "mp4"),
    DTS_X("qq_dts_x", "DT03", "mp4"),
    NAC("qq_nac", "TL01", "nac"),
    HI_RES("hires", "RS01", "flac"),
    LOSSLESS("lossless", "F000", "flac"),
    OGG_640("qq_ogg_640", "O801", "ogg", 640_000),
    HQ_OGG_320("exhigh", "O800", "ogg", 320_000),
    HQ_MP3_320("exhigh", "M800", "mp3", 320_000),
    HQ_OGG_192("exhigh", "O601", "ogg", 192_000),
    HQ_AAC_192("exhigh", "C600", "m4a", 192_000),
    STANDARD_MP3("standard", "M500", "mp3", 128_000),
    STANDARD_AAC("standard", "C400", "m4a", 96_000);

    fun filename(songMid: String, mediaMid: String): String = "$prefix$songMid$mediaMid.$format"

    companion object {
        /**
         * HQ is a tier, not a format. QQ only hosts some encodings per song: OGG 320 is
         * frequently absent (`404 file not exist` from the CDN) while MP3 320 or the 192 kbps
         * AAC/OGG variants exist. Try the common encoding first and keep 192 kbps fallbacks so a
         * missing 320 kbps file degrades within the tier instead of dropping to standard.
         */
        private val HQ_CANDIDATES = listOf(HQ_MP3_320, HQ_OGG_320, HQ_AAC_192, HQ_OGG_192)
        private val REGULAR_FALLBACK = listOf("lossless", "exhigh", "standard")
        private val AUTO_CANDIDATES = listOf(MASTER, STUDIO, HI_RES, LOSSLESS) +
            HQ_CANDIDATES + listOf(STANDARD_MP3, STANDARD_AAC)

        fun fallbackLevels(level: String): List<String> =
            when (level) {
                "qq_master" -> listOf("qq_master", "hires") + REGULAR_FALLBACK
                "hires", "qq_studio", "qq_surround", "dolby", "qq_dts_x", "qq_nac" ->
                    listOf(level) + REGULAR_FALLBACK
                "lossless" -> REGULAR_FALLBACK
                "higher", "exhigh" -> listOf(level, "standard")
                else -> listOf(level)
            }

        fun candidates(level: String, supportsDolby: Boolean, supportsDtsX: Boolean): List<QqMusicStreamQuality> {
            if (level == "auto") return AUTO_CANDIDATES
            return fallbackLevels(level).flatMap { tier ->
                when (tier) {
                    "higher", "exhigh" -> HQ_CANDIDATES
                    "dolby" -> if (supportsDolby) listOf(DOLBY, DOLBY_COMPAT) else emptyList()
                    "qq_dts_x" -> if (supportsDtsX) listOf(DTS_X) else emptyList()
                    "lossless" -> listOf(LOSSLESS, OGG_640)
                    else -> entries.filter { it.level == tier }
                }
            }
        }
    }
}
