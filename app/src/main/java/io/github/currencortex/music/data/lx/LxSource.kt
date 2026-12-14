package io.github.currencortex.music.data.lx

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.data.qishui.QishuiProtocol
import io.github.currencortex.music.data.song.*
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.security.MessageDigest

internal const val LX_MAX_SCRIPT_BYTES = 1024 * 1024
internal const val LX_MAX_RESPONSE_BYTES = 2 * 1024 * 1024
internal const val LX_CAPABILITY_VERSION = 5
internal val lxQualities = listOf(
    "128k", "320k", "flac", "flac24bit", "hires",
    "atmos", "atmos_plus", "master", "nac", "dtsx", "dolby",
)
internal enum class LxPlatform(val key: String, val label: String, val aliases: List<String> = emptyList()) {
    NETEASE("wy", "网易云"),
    QQ_MUSIC("tx", "QQ 音乐"),
    KUGOU("kg", "酷狗"),
    // CurrentMusic extension. Community scripts use `qs`; accept `qishui` as an alias and echo
    // whichever key the script declared back in the request.
    QISHUI("qs", "汽水音乐", listOf("qishui"));

    fun matches(value: String) = value == key || value in aliases
    internal fun sourceKeys() = listOf(key) + aliases

    companion object {
        fun from(song: Song) = when (song.musicSource) {
            MusicSource.QQ_MUSIC -> QQ_MUSIC
            MusicSource.KUGOU -> KUGOU
            MusicSource.QISHUI -> QISHUI
            else -> NETEASE
        }
    }
}
internal val lxPlatforms = linkedMapOf(
    "wy" to "网易云", "tx" to "QQ 音乐", "kg" to "酷狗", "qs" to "汽水音乐", "qishui" to "汽水音乐",
)

private fun lxCanonicalQuality(quality: String) = when (quality) {
    "dts", "qq_dts_x" -> "dtsx"
    "qq_nac" -> "nac"
    "qq_master" -> "master"
    "qq_studio" -> "atmos"
    "qq_surround" -> "atmos_plus"
    else -> quality
}

internal fun lxQualityLabel(platform: LxPlatform, quality: String) = when (platform) {
    LxPlatform.NETEASE -> when (quality) {
        "128k" -> "标准"
        "320k" -> "极高"
        "flac" -> "无损"
        "flac24bit" -> "24bit"
        "hires" -> "Hi-Res"
        "atmos" -> "高清臻音"
        "atmos_plus" -> "全景声"
        "master" -> "超清母带"
        "nac" -> "NAC"
        "dtsx" -> "DTS:X"
        "dolby" -> "杜比全景声"
        else -> quality
    }
    LxPlatform.QQ_MUSIC -> when (quality) {
        "128k" -> "标准"
        "320k" -> "HQ 高品质"
        "flac" -> "SQ 无损"
        "flac24bit" -> "24bit 无损"
        "hires" -> "Hi-Res 无损"
        "atmos" -> "臻品音质"
        "atmos_plus" -> "臻品全景声"
        "master" -> "臻品母带"
        "nac" -> "NAC"
        "dtsx" -> "DTS:X"
        "dolby" -> "杜比全景声"
        else -> quality
    }
    LxPlatform.KUGOU -> when (quality) {
        "128k" -> "标准"
        "320k" -> "高品"
        "flac" -> "无损"
        "flac24bit" -> "24bit 无损"
        "hires" -> "Hi-Res"
        "atmos" -> "蝰蛇全景声"
        "atmos_plus" -> "全景声"
        "master" -> "母带"
        "dolby" -> "杜比全景声"
        else -> quality
    }
    LxPlatform.QISHUI -> when (quality) {
        "128k" -> "标准"
        "320k" -> "极高"
        "flac" -> "无损"
        "flac24bit" -> "24bit 无损"
        "hires" -> "录音室"
        "atmos" -> "全景声"
        "atmos_plus" -> "沉浸环绕"
        "dolby" -> "杜比全景声"
        "master" -> "母带"
        else -> quality
    }
}

internal fun lxQualityLevel(platform: LxPlatform, quality: String) = when (platform) {
    LxPlatform.NETEASE, LxPlatform.KUGOU -> when (quality) {
        "master" -> AudioQuality.JYMASTER.value
        "atmos" -> AudioQuality.JYEFFECT.value
        "atmos_plus" -> AudioQuality.VIVID.value
        "dolby" -> AudioQuality.DOLBY.value
        "hires" -> AudioQuality.HIRES.value
        "flac24bit" -> "flac24bit"
        "flac" -> AudioQuality.LOSSLESS.value
        "320k" -> AudioQuality.EXHIGH.value
        else -> AudioQuality.STANDARD.value
    }
    LxPlatform.QQ_MUSIC -> when (quality) {
        "master" -> AudioQuality.QQ_MASTER.value
        "atmos" -> AudioQuality.QQ_STUDIO.value
        "atmos_plus" -> AudioQuality.QQ_SURROUND.value
        "nac" -> AudioQuality.QQ_NAC.value
        "dtsx" -> AudioQuality.QQ_DTS_X.value
        "dolby" -> AudioQuality.DOLBY.value
        "hires" -> AudioQuality.HIRES.value
        "flac24bit" -> "flac24bit"
        "flac" -> AudioQuality.LOSSLESS.value
        "320k" -> AudioQuality.EXHIGH.value
        else -> AudioQuality.STANDARD.value
    }
    LxPlatform.QISHUI -> when (quality) {
        "master", "hires", "flac24bit" -> AudioQuality.HIRES.value
        "atmos", "atmos_plus", "dolby" -> AudioQuality.SKY.value
        "flac" -> AudioQuality.LOSSLESS.value
        "320k" -> AudioQuality.EXHIGH.value
        else -> AudioQuality.STANDARD.value
    }
}

internal fun lxQualityFormat(quality: String) = when (quality) {
    "128k", "320k" -> "mp3"
    "nac" -> "nac"
    "dtsx", "dolby" -> "mp4"
    else -> "flac"
}

private fun LxPlatform.declaredQualities(sources: List<LxCapability>): List<String> =
    sources.asSequence().filter { matches(it.platform) }
        .flatMap { it.qualities.asSequence() }
        .filter { lxCanonicalQuality(it) in lxQualities }
        .distinct()
        .toList()

/** Keep the key the script actually declared so requests echo it back verbatim. */
private fun LxPlatform.declaredKey(sources: List<LxCapability>): String =
    sources.firstOrNull { matches(it.platform) }?.platform ?: key

private fun LxPlatform.qualities(sources: List<LxCapability>): List<String> {
    val declared = declaredQualities(sources).map(::lxCanonicalQuality).toSet()
    return lxQualities.filter { it in declared }
}

internal fun lxPlatformCapabilities(sources: List<LxCapability>, platform: LxPlatform): List<LxCapability> {
    val qualities = platform.qualities(sources)
    return if (qualities.isEmpty()) emptyList() else listOf(LxCapability(platform.declaredKey(sources), qualities))
}

internal fun lxNeteaseCapabilities(sources: List<LxCapability>): List<LxCapability> =
    lxPlatformCapabilities(sources, LxPlatform.NETEASE)

internal fun lxNormalizeCapabilities(sources: List<LxCapability>): List<LxCapability> =
    LxPlatform.entries.mapNotNull { platform ->
        platform.declaredQualities(sources).takeIf { it.isNotEmpty() }?.let {
            LxCapability(platform.declaredKey(sources), it)
        }
    }

@Serializable data class LxCapability(val platform: String, val qualities: List<String>)
@Serializable data class LxSourceInfo(val id: String, val name: String, val description: String = "",
    val version: String = "", val author: String = "", val homepage: String = "",
    val origin: String = "", val capabilities: List<LxCapability> = emptyList(), val capabilityVersion: Int = 0) {
    val summary get() = summary(LxPlatform.NETEASE)
    internal fun qualities(platform: LxPlatform): List<String> = platform.qualities(capabilities)
    internal fun summary(platform: LxPlatform) =
        (when {
            qualities(platform).isNotEmpty() -> platform.label
            capabilityVersion == 0 -> "待检测"
            else -> "未声明${platform.label}接口"
        }) +
        version.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
}
@Serializable internal data class LxStoredSource(val info: LxSourceInfo, val script: String,
    val performance: LxSourcePerformance = LxSourcePerformance(),
    val qqPerformance: LxSourcePerformance = LxSourcePerformance(),
    val kugouPerformance: LxSourcePerformance = LxSourcePerformance(),
    val qishuiPerformance: LxSourcePerformance = LxSourcePerformance(),
    val capabilitiesChecked: Boolean = false) {
    override fun toString() = "LxStoredSource(${info.id}, script=[private])"
}
enum class LxFailureReason {
    COPYRIGHT,
    UNAUTHORIZED,
    RATE_LIMITED,
    TIMEOUT,
    QUALITY_UNAVAILABLE,
    FAILED,
}

internal fun lxClassifyFailureReason(rawMessage: String?, httpStatus: Int? = null): LxFailureReason {
    val text = rawMessage.orEmpty().lowercase(java.util.Locale.ROOT)
    return when {
        httpStatus == 429 || text.contains("429") || text.contains("限流") || text.contains("频繁") ||
            text.contains("rate limit") || text.contains("too many") -> LxFailureReason.RATE_LIMITED
        httpStatus == 408 || httpStatus == 504 || text.contains("超时") || text.contains("timeout") ||
            text.contains("timed out") -> LxFailureReason.TIMEOUT
        httpStatus == 401 || httpStatus == 403 || text.contains("401") || text.contains("403") ||
            text.contains("权限") || text.contains("密钥") || text.contains("未登录") || text.contains("会员") ||
            text.contains("付费") || text.contains("unauthorized") || text.contains("forbidden") ||
            text.contains("invalid key") || text.contains("api key") || text.contains("vip") ||
            text.contains("token") || text.contains("过期") -> LxFailureReason.UNAUTHORIZED
        text.contains("版权") || text.contains("下架") || text.contains("copyright") ||
            text.contains("无此歌曲") || text.contains("not found") || httpStatus == 404 -> LxFailureReason.COPYRIGHT
        text.contains("音质") || text.contains("quality") || text.contains("不支持") ||
            text.contains("unsupported") || text.contains("无损") -> LxFailureReason.QUALITY_UNAVAILABLE
        else -> LxFailureReason.FAILED
    }
}

class LxSourceException(
    message: String,
    val qualityUnavailable: Boolean = false,
    val reason: LxFailureReason = LxFailureReason.FAILED,
) : java.io.IOException(message)

internal fun lxScriptInfo(script: String, origin: String = ""): LxSourceInfo {
    require(script.toByteArray(Charsets.UTF_8).size in 1..LX_MAX_SCRIPT_BYTES) { "音源脚本为空或超过 1 MB" }
    val header = Regex("^\\s*/\\*[\\s\\S]*?\\*/").find(script.removePrefix("\uFEFF"))?.value
        ?: throw IllegalArgumentException("不是有效的落雪音源：缺少脚本信息注释")
    val fields = Regex("(?m)^\\s*\\*?\\s*@(name|description|version|author|homepage)\\s+([^\\r\\n]+)")
        .findAll(header).associate { it.groupValues[1] to it.groupValues[2].trim() }
    val name = fields["name"].orEmpty()
    require(name.isNotBlank() && name.length <= 256) { "音源脚本缺少有效名称" }
    require(fields.values.all { it.length <= 8192 }) { "音源脚本信息过长" }
    val id = MessageDigest.getInstance("SHA-256").digest(script.toByteArray()).joinToString("") { "%02x".format(it) }
    return LxSourceInfo(id, name, fields["description"].orEmpty(), fields["version"].orEmpty(),
        fields["author"].orEmpty(), fields["homepage"].orEmpty(), origin)
}

internal fun lxCapabilities(value: JsonObject): List<LxCapability> {
    val sources = value["sources"] as? JsonObject ?: throw LxSourceException("音源未声明支持的平台")
    val declared = LxPlatform.entries.mapNotNull { platform ->
        platform.sourceKeys().firstNotNullOfOrNull { key ->
            val source = sources[key] as? JsonObject ?: return@firstNotNullOfOrNull null
            val actions = (source["actions"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if ((source["type"] as? JsonPrimitive)?.contentOrNull != "music" || "musicUrl" !in actions)
                return@firstNotNullOfOrNull null
            val qualities = (source["qualitys"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            LxCapability(key, qualities)
        }
    }
    return lxNormalizeCapabilities(declared).also {
        if (it.isEmpty()) throw LxSourceException("此音源没有声明网易云、QQ 音乐、酷狗或汽水播放接口")
    }
}

internal data class LxTrackRequest(val platform: String, val quality: String, val data: JsonObject)
internal val lxQqMid = Regex("[a-zA-Z0-9]{1,64}")
internal val lxKugouHash = Regex("[a-fA-F0-9]{32}")

private data class LxSongTarget(val id: String, val platform: LxPlatform, val sourceKey: String,
    val supported: List<String>, val declared: List<String>)

private fun lxSongTarget(song: Song, sources: List<LxCapability>): LxSongTarget {
    val platform = LxPlatform.from(song)
    val capability = lxPlatformCapabilities(sources, platform).firstOrNull()
        ?: throw LxSourceException("此音源没有声明${platform.label}播放接口，请切换音源")
    val declared = platform.declaredQualities(sources)
    val id = when (platform) {
        LxPlatform.NETEASE -> song.externalIds.neteaseId?.takeIf { (it.toLongOrNull() ?: 0) > 0 }
            ?: song.id.takeIf { song.musicSource == MusicSource.NETEASE && it > 0 }?.toString()
        LxPlatform.QQ_MUSIC -> song.qqMusic?.mid?.takeIf(lxQqMid::matches)
            ?: song.externalIds.qqMusicId?.takeIf(lxQqMid::matches)
        LxPlatform.KUGOU -> song.kugou?.hash?.takeIf(lxKugouHash::matches)?.uppercase()
            ?: song.externalIds.kugouId?.takeIf(lxKugouHash::matches)?.uppercase()
        LxPlatform.QISHUI -> song.qishui?.id?.takeIf(QishuiProtocol.MEDIA_ID::matches)
            ?: song.externalIds.qishuiId?.takeIf(QishuiProtocol.MEDIA_ID::matches)
    } ?: throw LxSourceException("歌曲缺少有效${platform.label} ID")
    return LxSongTarget(id, platform, capability.platform, capability.qualities, declared)
}

private val lxQualityPreferences: Map<AudioQuality, List<String>> = mapOf(
    AudioQuality.STANDARD to listOf("128k"),
    AudioQuality.HIGHER to listOf("128k"),
    AudioQuality.EXHIGH to listOf("320k", "128k"),
    AudioQuality.LOSSLESS to listOf("flac", "flac24bit", "hires"),
    AudioQuality.HIRES to listOf("hires", "flac24bit", "flac"),
    AudioQuality.JYEFFECT to listOf("atmos", "hires", "flac24bit", "flac"),
    AudioQuality.VIVID to listOf("atmos_plus", "atmos", "hires", "flac24bit", "flac"),
    AudioQuality.DOLBY to listOf("dolby", "atmos_plus", "atmos", "hires", "flac24bit", "flac"),
    AudioQuality.SKY to listOf("dolby", "atmos_plus", "atmos", "hires", "flac24bit", "flac"),
    AudioQuality.JYMASTER to listOf("master", "atmos_plus", "hires", "flac24bit", "flac"),
    AudioQuality.QQ_MASTER to listOf("master", "atmos_plus", "hires", "flac24bit", "flac"),
    AudioQuality.QQ_STUDIO to listOf("atmos", "hires", "flac24bit", "flac"),
    AudioQuality.QQ_SURROUND to listOf("atmos_plus", "atmos", "hires", "flac24bit", "flac"),
    AudioQuality.QQ_DTS_X to listOf("dtsx", "master", "atmos_plus", "atmos", "hires", "flac24bit", "flac"),
    AudioQuality.QQ_NAC to listOf("nac", "master", "atmos_plus", "atmos", "hires", "flac24bit", "flac"),
    AudioQuality.KUGOU_VIPER_MASTER to listOf("master", "hires", "flac24bit", "flac"),
    AudioQuality.KUGOU_VIPER_CLEAR to listOf("hires", "flac24bit", "master", "flac"),
    AudioQuality.KUGOU_VIPER_ATMOS to listOf("atmos_plus", "atmos", "dolby", "hires", "flac24bit", "flac"),
    AudioQuality.AUTO to listOf("master", "atmos", "hires", "flac24bit", "flac", "atmos_plus", "dolby", "dtsx", "nac", "320k", "128k"),
)

private val lxLossyFallbacks = listOf("320k", "128k")

/** Qishui scripts may advertise `master` through the HIRES picker; it must still resolve. */
private val lxQishuiQualityPreferences: Map<AudioQuality, List<String>> = mapOf(
    AudioQuality.HIRES to listOf("master", "hires", "flac24bit", "flac"),
)

private fun lxSelectedQuality(platform: LxPlatform, quality: AudioQuality, supported: List<String>): String {
    val preferences = if (platform == LxPlatform.QISHUI) {
        lxQishuiQualityPreferences[quality] ?: lxQualityPreferences[quality]
    } else lxQualityPreferences[quality]
    return (preferences.orEmpty() + lxLossyFallbacks).firstOrNull { it in supported }
        ?: supported.first()
}

private fun lxTrackRequest(song: Song, target: LxSongTarget, selected: String): LxTrackRequest {
    val pluginQualities = target.declared.ifEmpty { target.supported }
    val pluginQuality = pluginQualities.firstOrNull { it == selected }
        ?: pluginQualities.firstOrNull { lxCanonicalQuality(it) == selected }
        ?: selected
    val types = JsonArray(pluginQualities.map { buildJsonObject { put("type", it) } })
    val typeMap = buildJsonObject { pluginQualities.forEach { put(it, buildJsonObject { put("type", it) }) } }
    val isQq = target.platform == LxPlatform.QQ_MUSIC
    val isKugou = target.platform == LxPlatform.KUGOU
    val isQishui = target.platform == LxPlatform.QISHUI
    val mediaMid = song.qqMusic?.mediaMid?.takeIf(lxQqMid::matches) ?: target.id
    val albumMid = song.qqMusic?.albumMid?.takeIf(lxQqMid::matches)
    val songId = song.qqMusic?.songId?.takeIf { it > 0 }
    val kugouAlbumId = song.kugou?.albumId?.takeIf(String::isNotBlank)
    return LxTrackRequest(target.sourceKey, selected, buildJsonObject {
        put("source", target.sourceKey); put("action", "musicUrl")
        put("info", buildJsonObject {
            put("type", pluginQuality)
            put("musicInfo", buildJsonObject {
                put("source", target.sourceKey); put("songmid", target.id); put("name", song.name)
                put("singer", song.artists); put("albumName", song.album); put("img", song.cover)
                put("interval", "%02d:%02d".format(java.util.Locale.ROOT, song.durationMs / 60000, song.durationMs / 1000 % 60))
                put("_types", typeMap)
                put("types", types)
                if (isQq) {
                    put("strMediaMid", mediaMid)
                    songId?.let { put("songId", it) }
                    albumMid?.let {
                        put("albumId", it)
                        put("albumMid", it)
                    }
                }
                if (isKugou) {
                    put("hash", target.id)
                    kugouAlbumId?.let { put("albumId", it) }
                }
                if (isQishui) put("qishuiId", target.id)
                put("meta", buildJsonObject {
                    put("songId", target.id)
                    put("albumName", song.album)
                    if (isQq) {
                        put("strMediaMid", mediaMid)
                        put("qualitys", types)
                        put("_qualitys", typeMap)
                        put("picUrl", song.cover)
                        songId?.let { put("id", it) }
                        albumMid?.let {
                            put("albumId", it)
                            put("albumMid", it)
                        }
                    }
                    if (isKugou) {
                        put("hash", target.id)
                        put("qualitys", types)
                        put("_qualitys", typeMap)
                        put("picUrl", song.cover)
                        kugouAlbumId?.let { put("albumId", it) }
                    }
                    if (isQishui) {
                        put("qishuiId", target.id)
                        put("qualitys", types)
                        put("_qualitys", typeMap)
                        put("picUrl", song.cover)
                    }
                })
            })
        })
    })
}

internal fun lxTrackRequest(song: Song, quality: AudioQuality, sources: List<LxCapability>): LxTrackRequest {
    val target = lxSongTarget(song, sources)
    return lxTrackRequest(song, target, lxSelectedQuality(target.platform, quality, target.supported))
}

/** Exact-tier request for manual quality preflight; returns null when the script did not declare that tier. */
internal fun lxExactTrackRequest(song: Song, canonicalQuality: String, sources: List<LxCapability>): LxTrackRequest? {
    val target = lxSongTarget(song, sources)
    if (canonicalQuality !in target.supported) return null
    return lxTrackRequest(song, target, canonicalQuality)
}

/** Only an explicit per-track rejection permits AUTO to try the next declared quality. */
internal suspend fun lxResolveTrack(song: Song, quality: AudioQuality, sources: List<LxCapability>,
    resolve: suspend (JsonObject) -> String): Pair<LxTrackRequest, String> {
    val target = lxSongTarget(song, sources)
    val requests = if (quality == AudioQuality.AUTO) {
        val fallback = lxQualityPreferences.getValue(AudioQuality.AUTO).filter { it in target.supported }
            .ifEmpty { target.supported }
        fallback.map { level -> lxTrackRequest(song, target, level) }
    } else listOf(lxTrackRequest(song, target, lxSelectedQuality(target.platform, quality, target.supported)))
    for ((index, request) in requests.withIndex()) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        try { return request to resolve(request.data) }
        catch (error: LxSourceException) {
            if (!error.qualityUnavailable || index == requests.lastIndex) throw error
        }
    }
    error("No declared LX quality")
}
