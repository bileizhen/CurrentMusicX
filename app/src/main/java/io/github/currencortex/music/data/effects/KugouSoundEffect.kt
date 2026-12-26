package io.github.currencortex.music.data.effects

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.log10
import org.w3c.dom.Element

internal data class KugouEffectsInstallState(
    val loading: Boolean = false,
    val message: String? = null,
    val failed: Boolean = false,
    val progress: Int? = null,
    val removing: Boolean = false,
)

enum class KugouEffectCategory { FLAGSHIP, VIP_FLAGSHIP, DTS, EQUALIZER }

data class KugouArSpeaker(
    val x: Float,
    val y: Float,
    val z: Float,
    val type: Int,
    val freq: Int,
    val volume: Float,
)

/** Decoded ViPERCreativeCore native pipeline binary material parsed from Kugou `kugou.xml` / `.zip`. */
class KugouCreativeCoreMaterial(
    val coreVersionPacked: Int,
    val code: ByteArray,
    val pipeMain: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is KugouCreativeCoreMaterial &&
            coreVersionPacked == other.coreVersionPacked &&
            code.contentEquals(other.code) &&
            pipeMain.contentEquals(other.pipeMain))

    override fun hashCode(): Int {
        var r = coreVersionPacked
        r = 31 * r + code.contentHashCode()
        r = 31 * r + pipeMain.contentHashCode()
        return r
    }
}

enum class KugouSoundEffect(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val description: String,
    val category: KugouEffectCategory,
    val privilege: Int = 0,
    val eqGains: IntArray? = null,
    val surroundVal: Float = 0f,
    val surroundVolRatio: Float = 1f,
    val surroundVolMaxGain: Float = 8f,
    val dynamicBass: Boolean = false,
    val clearVoice: Boolean = false,
    val useSpeakerVpf: Boolean = false,
    val viper3d: Boolean = false,
    val atomsSurround: Boolean = false,
    val vinylLp: Boolean = false,
    val isolateAncientry: Boolean = false,
    val arRoomSize: Int = 0,
    val arSpeakers: List<KugouArSpeaker> = emptyList(),
    val blackDiamond: Boolean = false,
    val virtualizer: Boolean = false,
    val liyinPlus: Boolean = false,
    val creativeCoreQuery: String? = null,
    val creativeCoreFallbackVpf: String? = null,
    val dtsCode: String? = null,
    val officialCode: String? = null,
) {
    STEREO_3D(
        id = "stereo_3d",
        displayName = "3D 丽音",
        subtitle = "立体环绕 · 人声清晰",
        description = "酷狗经典 3D 丽音，通过 10 段频响优化与环绕声场增强立体感；外放时自动叠加外放声压配置。",
        category = KugouEffectCategory.FLAGSHIP,
        eqGains = intArrayOf(25, 33, 25, 0, 0, 17, 25, 33, 42, 50),
        surroundVal = 1.0f,
        surroundVolRatio = 2.0f,
        surroundVolMaxGain = 8.0f,
        useSpeakerVpf = true,
        officialCode = "A1",
    ),
    DYNAMIC_BASS(
        id = "dynamic_bass",
        displayName = "超重低音",
        subtitle = "深沉低频 · 律动澎湃",
        description = "强化低频下潜与弹性，适配流行、电音与摇滚等节奏感强的曲风。",
        category = KugouEffectCategory.FLAGSHIP,
        eqGains = intArrayOf(42, 42, 0, 0, 0, 0, -42, -42, -42, -42),
        dynamicBass = true,
        officialCode = "A2",
    ),
    CLEAR_VOICE(
        id = "clear_voice",
        displayName = "纯净人声",
        subtitle = "人声突出 · 清澈通透",
        description = "突出中频人声细节并降低伴奏遮蔽，适合民谣、播客与清唱曲目。",
        category = KugouEffectCategory.FLAGSHIP,
        clearVoice = true,
        officialCode = "A3",
    ),
    SURROUND_3D(
        id = "surround_3d",
        displayName = "3D 旋转",
        subtitle = "声源环绕 · 动态旋转",
        description = "模拟声源围绕听者动态旋转的 3D 立体空间听感，建议佩戴耳机使用。",
        category = KugouEffectCategory.FLAGSHIP,
        viper3d = true,
        officialCode = "A4",
    ),
    PANORAMA_51(
        id = "panorama_51",
        displayName = "5.1 全景",
        subtitle = "多声道全景环绕",
        description = "模拟 5.1 多声道虚拟环绕声场，开阔声场宽度与氛围层次。",
        category = KugouEffectCategory.FLAGSHIP,
        eqGains = intArrayOf(25, 33, 25, 0, 0, 17, 25, 33, 42, 50),
        atomsSurround = true,
        officialCode = "A6",
    ),
    VINYL_LP(
        id = "vinyl_lp",
        displayName = "黑胶唱片",
        subtitle = "模拟温暖黑胶质感",
        description = "复刻黑胶唱机温润模拟音色（默认 2010 / 78 RPM 风格）。",
        category = KugouEffectCategory.FLAGSHIP,
        vinylLp = true,
        officialCode = "A7",
    ),
    ANCIENTRY(
        id = "ancientry",
        displayName = "古风",
        subtitle = "空灵悠扬 · 人声分离",
        description = "中置人声与侧声场分离配合环境混响，呈现空灵通透的国风听感。",
        category = KugouEffectCategory.FLAGSHIP,
        isolateAncientry = true,
        officialCode = "A9",
    ),
    CONCERT(
        id = "concert",
        displayName = "演唱会",
        subtitle = "大型现场声场混响",
        description = "模拟演唱会现场 9 声源空间布局与大型场馆自然混响。",
        category = KugouEffectCategory.FLAGSHIP,
        arRoomSize = 1200,
        arSpeakers = listOf(
            KugouArSpeaker(0.0f, 13.8f, 0.0f, 0, 59, 1.608f),
            KugouArSpeaker(-5.5f, 9.5f, 0.0f, 0, 59, 0.72f),
            KugouArSpeaker(5.5f, 9.5f, 0.0f, 0, 29, 0.72f),
            KugouArSpeaker(-2.5f, 4.5f, 0.0f, 1, 59, 1.2f),
            KugouArSpeaker(2.5f, 4.5f, 0.0f, 2, 59, 1.2f),
            KugouArSpeaker(0.0f, 9.0f, 0.0f, 6, 30, 0.576f),
            KugouArSpeaker(-16.0f, 3.5f, 0.0f, 4, 59, 0.72f),
            KugouArSpeaker(16.0f, 3.5f, 0.0f, 3, 59, 0.72f),
            KugouArSpeaker(0.0f, -2.5f, 0.0f, 6, 30, 1.92f),
        ),
        officialCode = "A11",
    ),
    SPACE(
        id = "space",
        displayName = "空间声场",
        subtitle = "立体空间定位声场",
        description = "7 声源立体声场定位与近场空间混响，增强声音层次与距离感。",
        category = KugouEffectCategory.FLAGSHIP,
        arRoomSize = 180,
        arSpeakers = listOf(
            KugouArSpeaker(-2.1f, 2.44f, -1.0f, 0, 59, 1.1f),
            KugouArSpeaker(0.0f, 2.51f, 1.8f, 0, 59, 1.37f),
            KugouArSpeaker(2.1f, 2.44f, -1.0f, 0, 59, 1.1f),
            KugouArSpeaker(0.0f, 1.0f, 1.0f, 0, 30, 1.37f),
            KugouArSpeaker(-2.0f, -1.5f, -0.8f, 4, 59, 0.93f),
            KugouArSpeaker(2.0f, -1.5f, -0.8f, 5, 59, 0.93f),
            KugouArSpeaker(0.0f, 1.0f, -0.4f, 0, 30, 1.28f),
        ),
        officialCode = "A12",
    ),
    STEREO_3D_PLUS(
        id = "stereo_3d_plus",
        displayName = "3D 丽音 Plus",
        subtitle = "层次清晰 · 声入其境",
        description = "在原有 3D 丽音沉浸声场基础上，通过原版 AI 人声/伴奏分离与独立空间调音精细化处理人声与伴奏听感。首次启用将按需下载酷狗官方模型与推理组件。需有效酷狗 SVIP。",
        category = KugouEffectCategory.VIP_FLAGSHIP,
        privilege = 2,
        liyinPlus = true,
        officialCode = "A18",
    ),
    BLACK_DIAMOND(
        id = "black_diamond",
        displayName = "黑钻蝰蛇",
        subtitle = "SVIP 全频修复 · 黑胶 + 空间卷积",
        description = "调用黑钻蝰蛇原生双路径引擎：黑胶唱机谐波叠加专属空间 IRS 脉冲响应，耳机与外放自动切换调音曲线。需有效酷狗 SVIP。",
        category = KugouEffectCategory.VIP_FLAGSHIP,
        privilege = 2,
        blackDiamond = true,
        officialCode = "A14",
    ),
    LIVEHOUSE(
        id = "livehouse",
        displayName = "Livehouse",
        subtitle = "SVIP 现场引擎 · 沉浸声场",
        description = "实时下载官方 Livehouse ViPERCreativeCore 原生管线配置，还原近场 Live 空间反射与包围感。需有效酷狗 SVIP。",
        category = KugouEffectCategory.VIP_FLAGSHIP,
        privilege = 2,
        creativeCoreQuery = "Livehouse",
        officialCode = "A17",
    ),
    SPATIAL_3D(
        id = "spatial_3d",
        displayName = "3D 环绕",
        subtitle = "SVIP 三维空间 · 立体环绕",
        description = "优先加载官方云端 3D 环绕 ViPERCreativeCore 原生脚本，并附带内置 3D 空间 VPF 参数回退支持。需有效酷狗 SVIP。",
        category = KugouEffectCategory.VIP_FLAGSHIP,
        privilege = 2,
        creativeCoreQuery = "3D环绕",
        creativeCoreFallbackVpf = "3d_spatial_lower.vpf",
        officialCode = "A16",
    ),
    HIFI_LIVE(
        id = "hifi_live",
        displayName = "HiFi 现场",
        subtitle = "SVIP 虚拟声场 · 高清还原",
        description = "启用酷狗原生 Virtualizer 与环绕预处理（2.0x / 8 dB），并自动对齐 44.1 kHz / 48 kHz 高解析声场。需有效酷狗 SVIP。",
        category = KugouEffectCategory.VIP_FLAGSHIP,
        privilege = 2,
        virtualizer = true,
        officialCode = "A5",
    ),
    DTS_THEATER(
        id = "dts_theater",
        displayName = "DTS 环绕剧场",
        subtitle = "VIP · DTS 影院级环绕 (C4)",
        description = "按需下载酷狗官方 DTS 核心库并加载环绕剧场调音授权（模式 C4）。需有效酷狗 VIP。",
        category = KugouEffectCategory.DTS,
        privilege = 1,
        dtsCode = "C4",
        officialCode = "C4",
    ),
    DTS_VOCAL(
        id = "dts_vocal",
        displayName = "DTS 悦耳人声",
        subtitle = "VIP · DTS 人声增强 (C5)",
        description = "按需下载酷狗官方 DTS 核心库并加载悦耳人声调音授权（模式 C5）。需有效酷狗 VIP。",
        category = KugouEffectCategory.DTS,
        privilege = 1,
        dtsCode = "C5",
        officialCode = "C5",
    ),
    DTS_STAGE(
        id = "dts_stage",
        displayName = "DTS 悠扬舞台",
        subtitle = "VIP · DTS 舞台空间 (C6)",
        description = "按需下载酷狗官方 DTS 核心库并加载悠扬舞台调音授权（模式 C6）。需有效酷狗 VIP。",
        category = KugouEffectCategory.DTS,
        privilege = 1,
        dtsCode = "C6",
        officialCode = "C6",
    ),
    DTS_WIDE(
        id = "dts_wide",
        displayName = "DTS 浩渺声场",
        subtitle = "VIP · DTS 宽广声场 (C7)",
        description = "按需下载酷狗官方 DTS 核心库并加载浩渺声场调音授权（模式 C7）。需有效酷狗 VIP。",
        category = KugouEffectCategory.DTS,
        privilege = 1,
        dtsCode = "C7",
        officialCode = "C7",
    ),
    EQ_POP(
        id = "eq_pop",
        displayName = "流行",
        subtitle = "10 段均衡 · 甜美节奏",
        description = "酷狗官方 10 段均衡器「流行」预设，增强低频弹性与明亮高频。",
        category = KugouEffectCategory.EQUALIZER,
        eqGains = intArrayOf(58, 50, 17, 8, -25, -33, 17, 8, 33, 42),
    ),
    EQ_DANCE(
        id = "eq_dance",
        displayName = "舞曲",
        subtitle = "10 段均衡 · 强劲鼓点",
        description = "酷狗官方 10 段均衡器「舞曲」预设，强化低频节拍响应。",
        category = KugouEffectCategory.EQUALIZER,
        eqGains = intArrayOf(50, 58, 8, 17, -8, 8, -33, -50, -58, -67),
    ),
    EQ_ROCK(
        id = "eq_rock",
        displayName = "摇滚",
        subtitle = "10 段均衡 · 饱满张力",
        description = "酷狗官方 10 段均衡器「摇滚」预设，凸显中高频吉他与瞬态。",
        category = KugouEffectCategory.EQUALIZER,
        eqGains = intArrayOf(-40, -40, -30, -30, 25, 17, 33, 33, 0, 0),
    ),
    EQ_CLASSICAL(
        id = "eq_classical",
        displayName = "古典",
        subtitle = "10 段均衡 · 厅堂泛音",
        description = "酷狗官方 10 段均衡器「古典」预设，兼顾低频质感与弦乐光泽。",
        category = KugouEffectCategory.EQUALIZER,
        eqGains = intArrayOf(50, 42, -25, -17, 42, 33, -33, -25, 50, 33),
    ),
    EQ_VOCAL(
        id = "eq_vocal",
        displayName = "人声",
        subtitle = "10 段均衡 · 清晰口型",
        description = "酷狗官方 10 段均衡器「人声」预设，突显人声清晰度与空气感。",
        category = KugouEffectCategory.EQUALIZER,
        eqGains = intArrayOf(33, 25, -33, -50, 0, 0, 25, 33, 33, 42),
    ),
    EQ_BASS(
        id = "eq_bass",
        displayName = "低音",
        subtitle = "10 段均衡 · 温暖中低",
        description = "酷狗官方 10 段均衡器「低音」预设，着重中低频厚重氛围。",
        category = KugouEffectCategory.EQUALIZER,
        eqGains = intArrayOf(-42, -50, -33, -25, 25, 33, 42, 33, -25, -25),
    ),
    EQ_SOFT(
        id = "eq_soft",
        displayName = "柔和",
        subtitle = "10 段均衡 · 舒适耐听",
        description = "酷狗官方 10 段均衡器「柔和」预设，温润低频不刺耳，适合久听。",
        category = KugouEffectCategory.EQUALIZER,
        eqGains = intArrayOf(67, 58, 42, 33, 0, 0, 0, 0, 0, 0),
    );

    companion object {
        val flagship: List<KugouSoundEffect> = entries.filter { it.category == KugouEffectCategory.FLAGSHIP }
        val vipFlagship: List<KugouSoundEffect> = entries.filter { it.category == KugouEffectCategory.VIP_FLAGSHIP }
        val dtsEffects: List<KugouSoundEffect> = entries.filter { it.category == KugouEffectCategory.DTS }
        val equalizers: List<KugouSoundEffect> = entries.filter { it.category == KugouEffectCategory.EQUALIZER }
        fun byId(id: String?): KugouSoundEffect? = entries.firstOrNull { it.id == id }

        fun dtsModeForCode(code: String): Int? = when (code.trim().uppercase()) {
            "C4" -> 3
            "C5" -> 0
            "C6" -> 1
            "C7" -> 2
            else -> null
        }
    }
}

/** Online cloud/VIP/DTS preset returned by Kugou's sound effect catalog & search endpoints. */
data class KugouOnlineSoundEffect(
    val id: String,
    val name: String,
    val subtitle: String = "",
    val description: String = "",
    val ver: Int = 2,
    val privilege: Int = 0,
    val vpfUrl: String? = null,
    val vpfFallbackUrl: String? = null,
    val soundUrl: String? = null,
    val soundFallbackUrl: String? = null,
    val xmlUrl: String? = null,
    val xmlFallbackUrl: String? = null,
    val activeImageUrl: String? = null,
    val authorName: String? = null,
    val useCount: Long = 0L,
) {
    val choiceId: String get() = "online:$id"
    val dtsCode: String?
        get() = listOfNotNull(id, name, subtitle)
            .firstNotNullOfOrNull { Regex("""\bC[4-7]\b""", RegexOption.IGNORE_CASE).find(it)?.value?.uppercase() }
}

data class KugouVirtualClassify(
    val id: String,
    val name: String,
)

sealed interface KugouEffectChoice {
    val id: String
    val displayName: String
    val privilege: Int

    data class BuiltIn(val effect: KugouSoundEffect) : KugouEffectChoice {
        override val id: String get() = effect.id
        override val displayName: String get() = effect.displayName
        override val privilege: Int get() = effect.privilege
    }

    data class Online(val effect: KugouOnlineSoundEffect) : KugouEffectChoice {
        override val id: String get() = effect.choiceId
        override val displayName: String get() = effect.name
        override val privilege: Int get() = effect.privilege
    }
}

/**
 * Parses ViPER4WindowsX `.vpf` presets (both 814-byte Freestyle blocks and full Music/Movie/Freestyle presets)
 * into tagged native ViPER4Android commands consumed by `kugou_pcm_bridge.c`:
 * - `[1, paramId, value]` (single 4-byte int parameter)
 * - `[2, paramId, v1, v2]` (two 4-byte ints, e.g. 10-band EQ `0x10010` / `0x1003c`)
 */
internal object KugouVpfParser {
    private const val MAGIC = "ViPER4WindowsX"
    private const val HEADER_SIZE = 18
    private const val BASE_SIZE_SHORT = 24
    private const val BASE_SIZE_LONG = 0x170
    private const val MUSIC_SIZE = 740
    private const val MOVIE_SIZE = 744
    private const val FREESTYLE_SIZE = 796
    private const val MUSIC_ORIGIN = 0x2c0
    private const val MOVIE_ORIGIN = 0x5a4
    private const val FREESTYLE_ORIGIN = 0x88c
    private const val BASE_PARAM = 0x10002

    fun parseFreestyleCommands(bytes: ByteArray): IntArray =
        parseCommands(bytes, preferFreestyle = true, requireFreestyle = true)

    fun parseCommands(
        bytes: ByteArray,
        preferFreestyle: Boolean = false,
        requireFreestyle: Boolean = false,
    ): IntArray {
        require(bytes.size >= HEADER_SIZE + 4) { "VPF 文件大小无效" }
        val magic = bytes.copyOfRange(0, MAGIC.length).toString(Charsets.US_ASCII)
        require(magic == MAGIC) { "VPF 文件头无效" }

        val hasBase = (bytes[14].toInt() and 0xff) != 0
        val hasMusic = (bytes[15].toInt() and 0xff) != 0
        val hasMovie = (bytes[16].toInt() and 0xff) != 0
        val hasFreestyle = (bytes[17].toInt() and 0xff) != 0
        if (requireFreestyle) require(hasFreestyle) { "VPF 缺少 Freestyle 外放配置" }

        val blockSum = (if (hasMusic) MUSIC_SIZE else 0) +
            (if (hasMovie) MOVIE_SIZE else 0) +
            (if (hasFreestyle) FREESTYLE_SIZE else 0)
        val baseSize = when {
            !hasBase -> if (HEADER_SIZE + blockSum == bytes.size) 0 else errorSize()
            HEADER_SIZE + BASE_SIZE_SHORT + blockSum == bytes.size -> BASE_SIZE_SHORT
            HEADER_SIZE + BASE_SIZE_LONG + blockSum == bytes.size -> BASE_SIZE_LONG
            else -> errorSize()
        }

        val musicStart = HEADER_SIZE + baseSize
        val movieStart = musicStart + if (hasMusic) MUSIC_SIZE else 0
        val freestyleStart = movieStart + if (hasMovie) MOVIE_SIZE else 0

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return when {
            preferFreestyle && hasFreestyle -> parseFreestyleBlock(buf, freestyleStart)
            hasMusic -> parseMusicOrMovieBlock(buf, musicStart, MUSIC_ORIGIN, MUSIC_SIZE)
            hasMovie -> parseMusicOrMovieBlock(buf, movieStart, MOVIE_ORIGIN, MOVIE_SIZE)
            hasFreestyle -> parseFreestyleBlock(buf, freestyleStart)
            else -> throw IllegalArgumentException("VPF 不包含有效音效配置块")
        }
    }

    /**
     * Presets store 18 floats per equalizer; the 10 native bands use every other slot, and the two
     * lowest bands share the first one. Slot 18 would already be the compressor switch.
     */
    private fun equalizerBandOffset(band: Int): Int = (band - 1).coerceAtLeast(0) * 8

    private fun errorSize(): Nothing = throw IllegalArgumentException("VPF 文件大小无效")

    private fun parseFreestyleBlock(buf: ByteBuffer, blockStart: Int): IntArray {
        fun readInt(structOffset: Int): Int = buf.getInt(blockStart + (structOffset - FREESTYLE_ORIGIN))
        fun readFloat(structOffset: Int): Float = buf.getFloat(blockStart + (structOffset - FREESTYLE_ORIGIN))
        val out = ArrayList<Int>(96)
        fun cmd1(param: Int, value: Int) {
            out.add(1); out.add(param); out.add(value)
        }
        fun cmd2(param: Int, v1: Int, v2: Int) {
            out.add(2); out.add(param); out.add(v1); out.add(v2)
        }

        cmd1(BASE_PARAM, 0)         // 0x10002: convolver disabled by VPF (re-enabled separately if IRS is supplied)
        cmd1(BASE_PARAM + 0x33, 0)  // 0x10035

        val cureOn = if (readInt(0xb98) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x06, cureOn) // 0x10008

        val eqOn = if (readInt(0xaf8) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x0d, eqOn)   // 0x1000f
        cmd1(BASE_PARAM + 0x39, eqOn)   // 0x1003b
        if (eqOn != 0) {
            for (band in 0 until 10) {
                val lin = readFloat(0xafc + equalizerBandOffset(band))
                val dbScaled = if (lin > 0f) (20.0 * log10(lin.toDouble()) * 100.0).toInt() else 0
                cmd2(BASE_PARAM + 0x0e, band, dbScaled) // 0x10010
                cmd2(BASE_PARAM + 0x3a, band, dbScaled) // 0x1003c
            }
        }

        cmd1(BASE_PARAM + 0x0f, if (readInt(0xabc) != 0) 1 else 0) // 0x10011: VSE/VHS
        val reverbOn = if (readInt(0xad0) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x15, reverbOn) // 0x10017
        cmd1(BASE_PARAM + 0x3b, reverbOn) // 0x1003d

        val dynOn = if (readInt(0xb88) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x1b, dynOn)    // 0x1001d
        cmd1(BASE_PARAM + 0x41, dynOn)    // 0x10043

        val bassOn = if (readInt(0xaa0) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x24, bassOn)   // 0x10026
        if (bassOn != 0) {
            cmd1(BASE_PARAM + 0x26, readInt(0xaa8))                          // 0x10028: bass mode
            cmd1(BASE_PARAM + 0x27, (readFloat(0xaac) * 100.0f).toInt())     // 0x10029: bass freq
        }

        val clarityOn = if (readInt(0xab0) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x28, clarityOn) // 0x1002a
        if (clarityOn != 0) {
            cmd1(BASE_PARAM + 0x29, readInt(0xab4))                          // 0x1002b
            cmd1(BASE_PARAM + 0x2a, (readFloat(0xab8) * 100.0f).toInt())     // 0x1002c
        }

        val compOn = if (readInt(0xb44) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x47, compOn)   // 0x10049
        cmd1(BASE_PARAM + 0x58, compOn)   // 0x1005a

        cmd1(BASE_PARAM + 0x2b, if (readInt(0xac0) != 0) 1 else 0) // 0x1002d
        cmd1(BASE_PARAM + 0x2d, 0)                                 // 0x1002f: tube

        val postGain = (readFloat(0xba4) * 100.0f).toInt()
        cmd1(BASE_PARAM + 0x30, postGain) // 0x10032
        cmd1(BASE_PARAM + 0x45, postGain) // 0x10047
        return out.toIntArray()
    }

    private fun parseMusicOrMovieBlock(buf: ByteBuffer, blockStart: Int, origin: Int, blockSize: Int): IntArray {
        val blockEnd = blockStart + blockSize
        fun inBounds(rel: Int): Boolean = blockStart + rel + 4 <= blockEnd
        fun readInt(rel: Int): Int = if (inBounds(rel)) buf.getInt(blockStart + rel) else 0
        fun readFloat(rel: Int): Float = if (inBounds(rel)) buf.getFloat(blockStart + rel) else 0f
        val out = ArrayList<Int>(96)
        fun cmd1(param: Int, value: Int) {
            out.add(1); out.add(param); out.add(value)
        }
        fun cmd2(param: Int, v1: Int, v2: Int) {
            out.add(2); out.add(param); out.add(v1); out.add(v2)
        }

        // Block origins: 0x2c0 (Music, 740B) and 0x5a4 (Movie, 744B); DSP fields begin at +0x214 relative to origin.
        cmd1(BASE_PARAM, 0)         // 0x10002
        cmd1(BASE_PARAM + 0x33, 0)  // 0x10035

        val bassOn = if (readInt(0x214) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x24, bassOn) // 0x10026
        if (bassOn != 0) {
            cmd1(BASE_PARAM + 0x26, readInt(0x218))                      // 0x10028
            cmd1(BASE_PARAM + 0x27, (readFloat(0x21c) * 100.0f).toInt()) // 0x10029
        }

        val clarityOn = if (readInt(0x220) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x28, clarityOn) // 0x1002a
        if (clarityOn != 0) {
            cmd1(BASE_PARAM + 0x29, readInt(0x224))                      // 0x1002b
            cmd1(BASE_PARAM + 0x2a, (readFloat(0x228) * 100.0f).toInt()) // 0x1002c
        }

        val cureOn = if (readInt(0x22c) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x06, cureOn) // 0x10008
        if (cureOn != 0) {
            cmd1(BASE_PARAM + 0x07, readInt(0x230)) // 0x10009
        }

        cmd1(BASE_PARAM + 0x0f, if (readInt(0x234) != 0) 1 else 0) // 0x10011

        val reverbOn = if (readInt(0x238) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x15, reverbOn) // 0x10017
        cmd1(BASE_PARAM + 0x3b, reverbOn) // 0x1003d

        val eqOn = if (readInt(0x25c) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x0d, eqOn) // 0x1000f
        cmd1(BASE_PARAM + 0x39, eqOn) // 0x1003b
        if (eqOn != 0) {
            for (band in 0 until 10) {
                val lin = readFloat(0x260 + equalizerBandOffset(band))
                val dbScaled = if (lin > 0f) (20.0 * log10(lin.toDouble()) * 100.0).toInt() else 0
                cmd2(BASE_PARAM + 0x0e, band, dbScaled) // 0x10010
                cmd2(BASE_PARAM + 0x3a, band, dbScaled) // 0x1003c
            }
        }

        val compOn = if (readInt(0x2a8) != 0) 1 else 0
        cmd1(BASE_PARAM + 0x47, compOn) // 0x10049
        cmd1(BASE_PARAM + 0x58, compOn) // 0x1005a
        cmd1(BASE_PARAM + 0x2d, 0)      // 0x1002f

        val postGain = (readFloat(0x2dc) * 100.0f).toInt()
        cmd1(BASE_PARAM + 0x30, postGain) // 0x10032
        cmd1(BASE_PARAM + 0x45, postGain) // 0x10047
        // Keep origin documented for struct tracing
        @Suppress("UNUSED_VARIABLE") val ignoredOrigin = origin
        return out.toIntArray()
    }
}

/**
 * Parses `ViPERCreativeCore` XML scripts (direct XML bytes or `.zip` archive containing `kugou.xml` / `.xml`).
 * Mirrors `com.kugou.common.player.kugouplayer.ViPERCreativeCoreConfig.fromInputStream`.
 */
internal object KugouCreativeCoreParser {
    private const val MAX_XML_BYTES = 8 * 1024 * 1024

    fun parseXmlOrZip(bytes: ByteArray): KugouCreativeCoreMaterial {
        require(bytes.size >= 4) { "CreativeCore 文件为空" }
        val xmlBytes = if (bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            extractXmlFromZip(bytes)
        } else {
            require(bytes.size <= MAX_XML_BYTES) { "CreativeCore XML 超出大小限制" }
            bytes
        }
        return parseXml(xmlBytes)
    }

    private fun extractXmlFromZip(zipBytes: ByteArray): ByteArray {
        var fallbackXml: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.replace('\\', '/').lowercase()
                if (!entry.isDirectory && !name.contains("..") && name.endsWith(".xml")) {
                    val content = zis.readBounded(MAX_XML_BYTES)
                    if (name == "kugou.xml" || name.endsWith("/kugou.xml")) return content
                    if (fallbackXml == null) fallbackXml = content
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return fallbackXml ?: throw IllegalArgumentException("CreativeCore 压缩包中缺少 XML 配置")
    }

    private fun parseXml(xmlBytes: ByteArray): KugouCreativeCoreMaterial {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
        val root = doc.documentElement ?: throw IllegalArgumentException("CreativeCore XML 缺少根节点")
        require(root.tagName == "ViPERCreativeStudio") { "不支持的 CreativeCore 根节点: ${root.tagName}" }
        val audioEffect = firstChildElement(root, "AudioEffect")
            ?: throw IllegalArgumentException("CreativeCore XML 缺少 AudioEffect 节点")

        val version = childText(audioEffect, "Version").toIntOrNull() ?: 0
        require(version != 0) { "CreativeCore Version 无效" }

        val coreVersionStr = childText(audioEffect, "CoreVersion")
        val parts = coreVersionStr.split('.')
        require(parts.size == 3) { "CreativeCore CoreVersion 无效: $coreVersionStr" }
        val v0 = parts[0].toIntOrNull() ?: throw IllegalArgumentException("CoreVersion 格式错误")
        val v1 = parts[1].toIntOrNull() ?: throw IllegalArgumentException("CoreVersion 格式错误")
        val v2 = parts[2].toIntOrNull() ?: throw IllegalArgumentException("CoreVersion 格式错误")
        val coreVersionPacked = ((v0 and 0xff) shl 24) or ((v1 and 0xff) shl 16) or (v2 and 0xff)

        val codeText = childText(audioEffect, "Code")
        require(codeText.isNotEmpty()) { "CreativeCore 缺少 Code" }
        val code = Base64.getMimeDecoder().decode(codeText)

        val blocks = childText(audioEffect, "Blocks").toIntOrNull() ?: 0
        require(blocks > 0) { "CreativeCore Blocks 无效" }
        val pipeMain = java.io.ByteArrayOutputStream()
        for (i in 0 until blocks) {
            val blockB64 = childText(audioEffect, "Main$i")
            if (blockB64.isNotEmpty()) {
                pipeMain.write(Base64.getMimeDecoder().decode(blockB64))
            }
        }
        val mainBytes = pipeMain.toByteArray()
        require(mainBytes.isNotEmpty()) { "CreativeCore 管线数据为空" }
        return KugouCreativeCoreMaterial(
            coreVersionPacked = coreVersionPacked,
            code = code,
            pipeMain = mainBytes,
        )
    }

    private fun firstChildElement(parent: Element, tag: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && node.tagName == tag) return node
        }
        return null
    }

    private fun childText(parent: Element, tag: String): String =
        firstChildElement(parent, tag)?.textContent?.trim().orEmpty()

    private fun ZipInputStream.readBounded(maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = read(buf)
            if (n < 0) break
            total += n
            require(total <= maxBytes) { "CreativeCore XML 解压超出大小限制" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
