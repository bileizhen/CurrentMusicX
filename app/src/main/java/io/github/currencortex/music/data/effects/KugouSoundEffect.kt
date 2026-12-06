package io.github.currencortex.music.data.effects

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class KugouEffectsInstallState(
    val loading: Boolean = false,
    val message: String? = null,
    val failed: Boolean = false,
    val progress: Int? = null,
    val removing: Boolean = false,
)

enum class KugouEffectCategory { FLAGSHIP, EQUALIZER }

data class KugouArSpeaker(
    val x: Float,
    val y: Float,
    val z: Float,
    val type: Int,
    val freq: Int,
    val volume: Float,
)

enum class KugouSoundEffect(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val description: String,
    val category: KugouEffectCategory,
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
    ),
    DYNAMIC_BASS(
        id = "dynamic_bass",
        displayName = "超重低音",
        subtitle = "深沉低频 · 律动澎湃",
        description = "强化低频下潜与弹性，适配流行、电音与摇滚等节奏感强的曲风。",
        category = KugouEffectCategory.FLAGSHIP,
        eqGains = intArrayOf(42, 42, 0, 0, 0, 0, -42, -42, -42, -42),
        dynamicBass = true,
    ),
    CLEAR_VOICE(
        id = "clear_voice",
        displayName = "纯净人声",
        subtitle = "人声突出 · 清澈通透",
        description = "突出中频人声细节并降低伴奏遮蔽，适合民谣、播客与清唱曲目。",
        category = KugouEffectCategory.FLAGSHIP,
        clearVoice = true,
    ),
    SURROUND_3D(
        id = "surround_3d",
        displayName = "3D 旋转",
        subtitle = "声源环绕 · 动态旋转",
        description = "模拟声源围绕听者动态旋转的 3D 立体空间听感，建议佩戴耳机使用。",
        category = KugouEffectCategory.FLAGSHIP,
        viper3d = true,
    ),
    PANORAMA_51(
        id = "panorama_51",
        displayName = "5.1 全景",
        subtitle = "多声道全景环绕",
        description = "模拟 5.1 多声道虚拟环绕声场，开阔声场宽度与氛围层次。",
        category = KugouEffectCategory.FLAGSHIP,
        eqGains = intArrayOf(25, 33, 25, 0, 0, 17, 25, 33, 42, 50),
        atomsSurround = true,
    ),
    VINYL_LP(
        id = "vinyl_lp",
        displayName = "黑胶唱片",
        subtitle = "模拟温暖黑胶质感",
        description = "复刻黑胶唱机温润模拟音色（默认 2010 / 78 RPM 风格）。",
        category = KugouEffectCategory.FLAGSHIP,
        vinylLp = true,
    ),
    ANCIENTRY(
        id = "ancientry",
        displayName = "古风",
        subtitle = "空灵悠扬 · 人声分离",
        description = "中置人声与侧声场分离配合环境混响，呈现空灵通透的国风听感。",
        category = KugouEffectCategory.FLAGSHIP,
        isolateAncientry = true,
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
        val equalizers: List<KugouSoundEffect> = entries.filter { it.category == KugouEffectCategory.EQUALIZER }
        fun byId(id: String?): KugouSoundEffect? = entries.firstOrNull { it.id == id }
    }
}

/** Parses unmodified ViPER4WindowsX 814-byte .vpf freestyle blocks into ViPER4Android int commands. */
internal object KugouVpfParser {
    private const val EXPECTED_SIZE = 814
    private const val MAGIC = "ViPER4WindowsX"
    private const val FREESTYLE_BASE_OFFSET = 18
    private const val FREESTYLE_STRUCT_ORIGIN = 0x88c

    fun parseFreestyleCommands(bytes: ByteArray): IntArray {
        require(bytes.size == EXPECTED_SIZE) { "VPF 文件大小无效" }
        val magic = bytes.copyOfRange(0, MAGIC.length).toString(Charsets.US_ASCII)
        require(magic == MAGIC) { "VPF 文件头无效" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        fun fileOffset(structOffset: Int): Int = FREESTYLE_BASE_OFFSET + (structOffset - FREESTYLE_STRUCT_ORIGIN)
        fun readInt(structOffset: Int): Int = buf.getInt(fileOffset(structOffset))
        fun readFloat(structOffset: Int): Float = buf.getFloat(fileOffset(structOffset))

        val commands = ArrayList<Int>(48)
        fun put(param: Int, value: Int) {
            commands.add(param)
            commands.add(value)
        }

        val hasFreestyle = (bytes[17].toInt() and 0xff) != 0
        require(hasFreestyle) { "VPF 缺少 Freestyle 外放配置" }

        // Matches KugouPlayer::Viper4androidEffect::CommitVPFIRSSetting mode 8 (base = 0x10002)
        val base = 0x10002
        put(base, 0)         // 0x10002: convolver disabled
        put(base + 0x33, 0)  // 0x10035: convolver dual disabled

        val cureOn = if (readInt(0xb98) != 0) 1 else 0
        put(base + 0x06, cureOn) // 0x10008: VHE/Cure enable

        val eqOn = if (readInt(0xaf8) != 0) 1 else 0
        put(base + 0x0d, eqOn)   // 0x1000f
        put(base + 0x39, eqOn)   // 0x1003b
        if (eqOn != 0) {
            for (band in 0 until 10) {
                val lin = readFloat(0xafc + band * 8)
                val dbScaled = if (lin >= 0f) (20.0 * kotlin.math.log10(lin.toDouble()) * 100.0).toInt() else 0
                put(base + 0x0e, (band shl 16) or (dbScaled and 0xffff))
            }
        }

        val surrOn = if (readInt(0xabc) != 0) 1 else 0
        put(base + 0x0f, surrOn) // 0x10011

        val reverbOn = if (readInt(0xad0) != 0) 1 else 0
        put(base + 0x15, reverbOn) // 0x10017
        put(base + 0x3b, reverbOn) // 0x1003d

        val dynOn = if (readInt(0xb88) != 0) 1 else 0
        put(base + 0x1b, dynOn)    // 0x1001d
        put(base + 0x41, dynOn)    // 0x10043

        val bassOn = if (readInt(0xaa0) != 0) 1 else 0
        put(base + 0x24, bassOn)   // 0x10026

        val clarityOn = if (readInt(0xab0) != 0) 1 else 0
        put(base + 0x28, clarityOn) // 0x1002a

        val compOn = if (readInt(0xb44) != 0) 1 else 0
        put(base + 0x47, compOn)   // 0x10049
        put(base + 0x58, compOn)   // 0x1005a

        put(base + 0x2b, if (readInt(0xac0) != 0) 1 else 0) // 0x1002d
        put(base + 0x2d, 0)                                 // 0x1002f: tube off

        val postGain = (readFloat(0xba4) * 100.0f).toInt()
        put(base + 0x30, postGain) // 0x10032
        put(base + 0x45, postGain) // 0x10047
        return commands.toIntArray()
    }
}
