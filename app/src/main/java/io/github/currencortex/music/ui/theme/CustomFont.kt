package io.github.currencortex.music.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font as PlatformFont
import android.graphics.fonts.FontFamily as PlatformFontFamily
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.res.ResourcesCompat
import io.github.currencortex.music.R
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val LocalCustomFont = staticCompositionLocalOf<FontFamily?> { null }
val LocalCustomTypeface = staticCompositionLocalOf<Typeface?> { null }
val LocalAppearanceFontProfile = staticCompositionLocalOf { FontOpticalProfile.SYSTEM }

private val validName = Regex("[0-9a-f-]{36}\\.font")
private const val MAX_FONT_BYTES = 64L * 1024 * 1024
internal val VariableWeightStops = listOf(400, 430, 450, 500, 520, 550, 560, 600, 700)

/**
 * Complete resolved font bundle produced asynchronously for [LeiTheme] and font previews.
 * Pairs a true multi-weight / variable Compose [fontFamily], a Canvas [typeface], and
 * the font's [FontOpticalProfile] for dark-mode halation & x-height calibration.
 */
@Immutable
data class ResolvedAppearanceFont(
    val fontFamily: FontFamily?,
    val typeface: Typeface?,
    val profile: FontOpticalProfile,
) {
    companion object {
        val System = ResolvedAppearanceFont(
            fontFamily = null,
            typeface = null,
            profile = FontOpticalProfile.SYSTEM,
        )
    }
}

/**
 * Variable OPPO Sans family backed by `res/font/oppo_sans_regular.ttf` (`wght: 100..700`).
 * Exposes continuous optical intermediate weights (430, 450, 520, 550, 560) for crisp light-mode
 * ink and dark-mode halation compensation with zero synthetic faux bold.
 */
@OptIn(ExperimentalTextApi::class)
val OppoSansFontFamily: FontFamily by lazy {
    FontFamily(
        VariableWeightStops.map { weight ->
            Font(
                resId = R.font.oppo_sans_regular,
                weight = FontWeight(weight),
                loadingStrategy = FontLoadingStrategy.Async,
                variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
            )
        },
    )
}

/**
 * Paired two-weight LXGW WenKai family backed by `lxgw_wenkai_regular.ttf` (400) and
 * `lxgw_wenkai_medium.ttf` (500). Maps SemiBold (600) to Medium (500) so UI chrome never triggers
 * muddy faux-bold synthesis, while leaving Bold (700+) available if Lyrics explicitly enables synthesis.
 * Shared across global appearance and Lyrics surfaces to avoid duplicate font loading.
 */
val WenkaiFontFamily: FontFamily by lazy {
    FontFamily(
        Font(R.font.lxgw_wenkai_regular, weight = FontWeight.Normal, loadingStrategy = FontLoadingStrategy.Async),
        Font(R.font.lxgw_wenkai_medium, weight = FontWeight.Medium, loadingStrategy = FontLoadingStrategy.Async),
        Font(R.font.lxgw_wenkai_medium, weight = FontWeight.SemiBold, loadingStrategy = FontLoadingStrategy.Async),
    )
}

private fun fontFile(context: Context, name: String): File? =
    name.takeIf { validName.matches(it) }?.let { File(context.filesDir, "custom-fonts/$it") }

internal fun loadCustomTypeface(context: Context, name: String): Typeface? =
    resolveCustomTypeface(context, name, weight = 400)

/**
 * Loads a Canvas/View [Typeface] for [name] at the requested optical [weight].
 * Uses variable-axis `wght` settings when available (OPPO Sans & variable imported `.font` files)
 * and pairs `lxgw_wenkai_regular` / `lxgw_wenkai_medium` for WenKai.
 */
fun resolveCustomTypeface(context: Context, name: String, weight: Int = 400): Typeface? {
    val clampedWeight = weight.coerceIn(100, 900)
    return when {
        name.isBlank() -> null
        name == BUILT_IN_OPPO_FONT -> loadVariableResourceTypeface(context, R.font.oppo_sans_regular, clampedWeight)
        name == BUILT_IN_WENKAI_FONT -> runCatching {
            val resId = if (clampedWeight >= 480) R.font.lxgw_wenkai_medium else R.font.lxgw_wenkai_regular
            ResourcesCompat.getFont(context, resId)
        }.getOrNull()
        name.startsWith(SYSTEM_FONT_PREFIX) -> name.removePrefix(SYSTEM_FONT_PREFIX)
            .takeIf { it.isNotBlank() }?.let { loadSystemTypeface(it, clampedWeight) }
        else -> fontFile(context, name)?.takeIf { it.isFile }?.let { file ->
            runCatching {
                val isVariable = hasVariableWeightAxis(file)
                val builder = Typeface.Builder(file)
                if (isVariable) {
                    builder.setFontVariationSettings("'wght' $clampedWeight")
                }
                val built = builder.build()
                if (built != null && !isVariable && clampedWeight != 400) {
                    if (Build.VERSION.SDK_INT >= 28) {
                        Typeface.create(built, clampedWeight, false)
                    } else if (clampedWeight >= 500) {
                        Typeface.create(built, Typeface.BOLD)
                    } else {
                        built
                    }
                } else {
                    built
                }
            }.getOrNull()
        }
    }
}

private fun loadVariableResourceTypeface(context: Context, resId: Int, weight: Int): Typeface? {
    if (Build.VERSION.SDK_INT >= 29) {
        val custom = runCatching {
            val font = PlatformFont.Builder(context.resources, resId)
                .setFontVariationSettings("'wght' $weight")
                .build()
            Typeface.CustomFallbackBuilder(PlatformFontFamily.Builder(font).build())
                .setSystemFallback("sans-serif")
                .build()
        }.getOrNull()
        if (custom != null) return custom
    }
    return runCatching {
        val base = ResourcesCompat.getFont(context, resId) ?: return@runCatching null
        when {
            Build.VERSION.SDK_INT >= 28 && weight != 400 -> Typeface.create(base, weight, false)
            Build.VERSION.SDK_INT < 28 && weight >= 500 -> Typeface.create(base, Typeface.BOLD)
            else -> base
        }
    }.getOrNull()
}

@OptIn(ExperimentalTextApi::class)
internal fun resolveAppearanceFontSync(context: Context, name: String): ResolvedAppearanceFont = when {
    name.isBlank() -> ResolvedAppearanceFont.System
    name == BUILT_IN_OPPO_FONT -> ResolvedAppearanceFont(
        fontFamily = OppoSansFontFamily,
        typeface = resolveCustomTypeface(context, name, weight = 400),
        profile = FontOpticalProfile.OPPO_SANS_VAR,
    )
    name == BUILT_IN_WENKAI_FONT -> ResolvedAppearanceFont(
        fontFamily = WenkaiFontFamily,
        typeface = resolveCustomTypeface(context, name, weight = 400),
        profile = FontOpticalProfile.WENKAI,
    )
    name.startsWith(SYSTEM_FONT_PREFIX) -> {
        val familyName = name.removePrefix(SYSTEM_FONT_PREFIX).trim()
        if (familyName.isEmpty()) ResolvedAppearanceFont.System
        else {
            val (family, isVariable) = loadSystemFontBundle(familyName)
            ResolvedAppearanceFont(
                fontFamily = family,
                typeface = loadSystemTypeface(familyName, weight = 400),
                profile = if (isVariable) FontOpticalProfile.IMPORTED_VAR else FontOpticalProfile.SYSTEM,
            )
        }
    }
    else -> {
        val file = fontFile(context, name)?.takeIf { it.isFile }
        if (file == null) {
            ResolvedAppearanceFont.System
        } else {
            val isVariable = hasVariableWeightAxis(file)
            val fontFamily = if (isVariable) {
                runCatching {
                    FontFamily(
                        VariableWeightStops.map { w ->
                            Font(
                                file = file,
                                weight = FontWeight(w),
                                variationSettings = FontVariation.Settings(FontVariation.weight(w)),
                            )
                        },
                    )
                }.getOrNull()
            } else {
                runCatching { FontFamily(Font(file = file, weight = FontWeight.Normal)) }.getOrNull()
            }
            val typeface = resolveCustomTypeface(context, name, weight = 400)
            ResolvedAppearanceFont(
                fontFamily = fontFamily ?: typeface?.let(::FontFamily),
                typeface = typeface,
                profile = if (isVariable) FontOpticalProfile.IMPORTED_VAR else FontOpticalProfile.IMPORTED_STATIC,
            )
        }
    }
}

/**
 * Resolves [name] asynchronously on `Dispatchers.IO` while keeping the previously active font
 * displayed until its replacement is ready (zero-FOUT / zero default-font flash).
 */
@Composable
fun rememberAppearanceFont(name: String): ResolvedAppearanceFont {
    val context = LocalContext.current
    val resolved by produceState(
        initialValue = when (name) {
            "" -> ResolvedAppearanceFont.System
            BUILT_IN_OPPO_FONT -> ResolvedAppearanceFont(OppoSansFontFamily, null, FontOpticalProfile.OPPO_SANS_VAR)
            BUILT_IN_WENKAI_FONT -> ResolvedAppearanceFont(WenkaiFontFamily, null, FontOpticalProfile.WENKAI)
            else -> ResolvedAppearanceFont.System
        },
        key1 = context,
        key2 = name,
    ) {
        if (name.isBlank()) {
            value = ResolvedAppearanceFont.System
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            resolveAppearanceFontSync(context, name)
        }
    }
    return resolved
}

@Composable
fun rememberCustomTypeface(name: String): Typeface? = rememberAppearanceFont(name).typeface

@Composable
fun rememberCustomFont(name: String): FontFamily? = rememberAppearanceFont(name).fontFamily

/**
 * Inspects an SFNT/TrueType/OpenType font file header (< 0.2 ms I/O, never reads full font body)
 * to detect whether it contains an `fvar` table defining a variable `wght` axis.
 */
fun hasVariableWeightAxis(file: File): Boolean = runCatching {
    if (!file.isFile || file.length() < 12L) return@runCatching false
    RandomAccessFile(file, "r").use { raf ->
        val fileLength = raf.length()
        val fontOffset = resolveSfntOffset(raf, fileLength) ?: return@runCatching false
        if (fontOffset + 12L > fileLength) return@runCatching false
        raf.seek(fontOffset + 4L)
        val numTables = raf.readUnsignedShort().coerceAtMost(256)
        val tableDirEnd = fontOffset + 12L + numTables * 16L
        if (tableDirEnd > fileLength) return@runCatching false
        raf.seek(fontOffset + 12L)

        var fvarOffset = -1L
        var fvarLength = 0L
        for (i in 0 until numTables) {
            val tag = raf.readInt()
            raf.skipBytes(4) // checksum
            val offset = raf.readInt().toLong() and 0xFFFFFFFFL
            val length = raf.readInt().toLong() and 0xFFFFFFFFL
            if (tag == TAG_FVAR) {
                fvarOffset = offset
                fvarLength = length
                break
            }
        }
        if (fvarOffset < 0L || fvarLength < 16L || fvarOffset + fvarLength > fileLength) return@runCatching false
        raf.seek(fvarOffset)
        val fvarHeader = ByteArray(fvarLength.coerceAtMost(2048L).toInt())
        raf.readFully(fvarHeader)
        parseFvarHasWeightAxis(fvarHeader, 0, fvarHeader.size)
    }
}.getOrDefault(false)

/** Pure-JVM overload for testing SFNT `fvar` `wght` axis detection on in-memory font bytes. */
internal fun hasVariableWeightAxis(bytes: ByteArray): Boolean {
    if (bytes.size < 12) return false
    val fontOffset = resolveSfntOffset(bytes) ?: return false
    if (fontOffset < 0 || fontOffset + 12 > bytes.size) return false
    val numTables = readUInt16BE(bytes, fontOffset + 4).coerceAtMost(256)
    if (fontOffset + 12 + numTables * 16 > bytes.size) return false

    for (i in 0 until numTables) {
        val recordOffset = fontOffset + 12 + i * 16
        val tag = readInt32BE(bytes, recordOffset)
        if (tag == TAG_FVAR) {
            val offset = readInt32BE(bytes, recordOffset + 8)
            val length = readInt32BE(bytes, recordOffset + 12)
            if (offset < 0 || length < 16 || offset.toLong() + length.toLong() > bytes.size.toLong()) return false
            return parseFvarHasWeightAxis(bytes, offset, length)
        }
    }
    return false
}

private const val TAG_TTCF = 0x74746366 // 'ttcf'
private const val TAG_OTTO = 0x4F54544F // 'OTTO'
private const val TAG_TRUE = 0x74727565 // 'true'
private const val TAG_TYP1 = 0x74797031 // 'typ1'
private const val TAG_SFNT_TTF = 0x00010000
private const val TAG_FVAR = 0x66766172 // 'fvar'
private const val TAG_WGHT = 0x77676874 // 'wght'

private fun isSupportedSfntVersion(tag: Int): Boolean =
    tag == TAG_SFNT_TTF || tag == TAG_OTTO || tag == TAG_TRUE || tag == TAG_TYP1

private fun resolveSfntOffset(raf: RandomAccessFile, fileLength: Long): Long? {
    raf.seek(0L)
    val magic = raf.readInt()
    if (isSupportedSfntVersion(magic)) return 0L
    if (magic == TAG_TTCF && fileLength >= 16L) {
        raf.seek(8L)
        val numFonts = raf.readInt()
        if (numFonts <= 0) return null
        val firstOffset = raf.readInt().toLong() and 0xFFFFFFFFL
        if (firstOffset + 4L > fileLength) return null
        raf.seek(firstOffset)
        return if (isSupportedSfntVersion(raf.readInt())) firstOffset else null
    }
    return null
}

private fun resolveSfntOffset(bytes: ByteArray): Int? {
    val magic = readInt32BE(bytes, 0)
    if (isSupportedSfntVersion(magic)) return 0
    if (magic == TAG_TTCF && bytes.size >= 16) {
        val numFonts = readInt32BE(bytes, 8)
        if (numFonts <= 0) return null
        val firstOffset = readInt32BE(bytes, 12)
        if (firstOffset < 0 || firstOffset + 4 > bytes.size) return null
        return if (isSupportedSfntVersion(readInt32BE(bytes, firstOffset))) firstOffset else null
    }
    return null
}

private fun parseFvarHasWeightAxis(bytes: ByteArray, fvarOffset: Int, fvarLength: Int): Boolean {
    if (fvarLength < 16 || fvarOffset + 16 > bytes.size) return false
    val axesArrayOffset = readUInt16BE(bytes, fvarOffset + 4)
    val axisCount = readUInt16BE(bytes, fvarOffset + 8).coerceAtMost(64)
    val axisSize = readUInt16BE(bytes, fvarOffset + 10)
    if (axisSize < 16) return false
    val axesStart = fvarOffset + axesArrayOffset
    for (i in 0 until axisCount) {
        val pos = axesStart + i * axisSize
        if (pos + 16 > fvarOffset + fvarLength || pos + 16 > bytes.size) break
        val axisTag = readInt32BE(bytes, pos)
        val minValue = readInt32BE(bytes, pos + 4)
        val maxValue = readInt32BE(bytes, pos + 12)
        if (axisTag == TAG_WGHT && maxValue > minValue) return true
    }
    return false
}

private fun readUInt16BE(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

private fun readInt32BE(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)

/** Copies into app-private storage so the font stays available after reboot or provider removal. */
fun importCustomFont(context: Context, uri: Uri): String {
    val name = "${UUID.randomUUID()}.font"
    val file = requireNotNull(fontFile(context, name))
    file.parentFile?.mkdirs()
    try {
        val source = requireNotNull(context.contentResolver.openInputStream(uri)) { "无法读取字体文件" }
        source.use { input ->
            file.outputStream().use { output ->
                val buffer = ByteArray(32 * 1024); var size = 0L
                while (true) {
                    val n = input.read(buffer); if (n < 0) break
                    size += n; require(size <= MAX_FONT_BYTES) { "字体文件超过 64 MB" }
                    output.write(buffer, 0, n)
                }
                require(size > 0) { "字体文件为空" }
            }
        }
        requireNotNull(Typeface.Builder(file).build()) { "文件不是有效的字体" }
        return name
    } catch (e: Exception) { file.delete(); throw e }
}

fun deleteCustomFont(context: Context, name: String) {
    fontFile(context, name)?.let { it.delete(); File(it.parentFile, "$name.name").delete() }
}
