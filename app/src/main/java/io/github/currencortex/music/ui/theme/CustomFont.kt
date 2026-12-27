package io.github.currencortex.music.ui.theme

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font as PlatformFont
import android.graphics.fonts.FontFamily as PlatformFontFamily
import android.net.Uri
import android.os.Build
import androidx.annotation.FontRes
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.res.ResourcesCompat
import io.github.currencortex.music.R
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val LocalCustomFont = staticCompositionLocalOf<FontFamily?> { null }
val LocalCustomTypeface = staticCompositionLocalOf<Typeface?> { null }
val LocalAppearanceFontProfile = staticCompositionLocalOf { FontOpticalProfile.SYSTEM }

private val validName = Regex("[0-9a-f-]{36}\\.font")
private const val MAX_FONT_BYTES = 64L * 1024 * 1024
internal const val MIN_VALID_BUNDLED_FONT_BYTES = 12L
private const val CUSTOM_TYPEFACE_CACHE_LIMIT = 24
private const val CUSTOM_APPEARANCE_CACHE_LIMIT = 8
internal val VariableWeightStops = listOf(400, 430, 450, 500, 520, 550, 560, 600, 700)

internal enum class BundledFontSpec(@FontRes val resId: Int, val filePrefix: String) {
    OppoSans(R.font.oppo_sans_regular, "oppo_sans_regular"),
    WenkaiRegular(R.font.lxgw_wenkai_regular, "lxgw_wenkai_regular"),
    WenkaiMedium(R.font.lxgw_wenkai_medium, "lxgw_wenkai_medium"),
}

private data class BundledTypefaceKey(val spec: BundledFontSpec, val variableWeight: Int?)
private data class ImportedTypefaceKey(val path: String, val lastModified: Long, val length: Long, val weight: Int)
private data class ImportedFontKey(val path: String, val lastModified: Long, val length: Long)
private data class SystemTypefaceKey(val family: String, val weight: Int)

private val bundledTypefaceCache = ConcurrentHashMap<BundledTypefaceKey, Typeface>()
private val bundledFileCache = ConcurrentHashMap<BundledFontSpec, File>()
private val bundledMappedBufferCache = ConcurrentHashMap<BundledFontSpec, ByteBuffer>()
private val bundledSpecLocks: Map<BundledFontSpec, Any> = BundledFontSpec.entries.associateWith { Any() }

@Volatile
private var cachedAppVersionStamp: String? = null

private val importedTypefaceCache = object : LinkedHashMap<ImportedTypefaceKey, Typeface>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ImportedTypefaceKey, Typeface>?): Boolean =
        size > CUSTOM_TYPEFACE_CACHE_LIMIT
}
private val importedAppearanceCache = object : LinkedHashMap<ImportedFontKey, ResolvedAppearanceFont>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ImportedFontKey, ResolvedAppearanceFont>?): Boolean =
        size > CUSTOM_APPEARANCE_CACHE_LIMIT
}
private val systemTypefaceCache = object : LinkedHashMap<SystemTypefaceKey, Typeface>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SystemTypefaceKey, Typeface>?): Boolean =
        size > CUSTOM_TYPEFACE_CACHE_LIMIT
}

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
 * Async Compose [AndroidFont] backed by a lazily extracted, file-mmapped bundled TTF.
 * Avoids Android's compressed-resource `ByteBuffer.allocateDirect` Java-heap spike (22–26 MB per
 * font load) while keeping APK fonts compressed on disk and sharing cached [Typeface] instances
 * with Canvas/View callers.
 */
@OptIn(ExperimentalTextApi::class)
internal class BundledFileBackedFont(
    val spec: BundledFontSpec,
    override val weight: FontWeight,
    override val style: FontStyle = FontStyle.Normal,
    val variableWeight: Int? = null,
) : AndroidFont(
    loadingStrategy = FontLoadingStrategy.Async,
    typefaceLoader = BundledFileBackedTypefaceLoader,
    variationSettings = if (variableWeight != null) {
        FontVariation.Settings(FontVariation.weight(variableWeight))
    } else {
        FontVariation.Settings()
    },
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BundledFileBackedFont) return false
        return spec == other.spec &&
            weight == other.weight &&
            style == other.style &&
            variableWeight == other.variableWeight
    }

    override fun hashCode(): Int {
        var result = spec.hashCode()
        result = 31 * result + weight.hashCode()
        result = 31 * result + style.hashCode()
        result = 31 * result + (variableWeight ?: 0)
        return result
    }

    override fun toString(): String =
        "BundledFileBackedFont(spec=$spec, weight=$weight, style=$style, variableWeight=$variableWeight)"
}

private object BundledFileBackedTypefaceLoader : AndroidFont.TypefaceLoader {
    override fun loadBlocking(context: Context, font: AndroidFont): Typeface? {
        val bundled = font as? BundledFileBackedFont ?: return null
        return loadBundledResourceTypeface(context, bundled.spec, bundled.variableWeight)
    }

    override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface? {
        val bundled = font as? BundledFileBackedFont ?: return null
        return withContext(Dispatchers.IO) {
            loadBundledResourceTypeface(context, bundled.spec, bundled.variableWeight)
        }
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
            BundledFileBackedFont(
                spec = BundledFontSpec.OppoSans,
                weight = FontWeight(weight),
                variableWeight = weight,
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
        BundledFileBackedFont(BundledFontSpec.WenkaiRegular, weight = FontWeight.Normal),
        BundledFileBackedFont(BundledFontSpec.WenkaiMedium, weight = FontWeight.Medium),
        BundledFileBackedFont(BundledFontSpec.WenkaiMedium, weight = FontWeight.SemiBold),
    )
}

private fun fontFile(context: Context, name: String): File? =
    name.takeIf { validName.matches(it) }?.let { File(context.filesDir, "custom-fonts/$it") }

internal fun cachedCustomTypeface(name: String, weight: Int = 400): Typeface? {
    val clampedWeight = weight.coerceIn(100, 900)
    return when {
        name == BUILT_IN_OPPO_FONT -> bundledTypefaceCache[BundledTypefaceKey(BundledFontSpec.OppoSans, clampedWeight)]
        name == BUILT_IN_WENKAI_FONT -> {
            val spec = if (clampedWeight >= 480) BundledFontSpec.WenkaiMedium else BundledFontSpec.WenkaiRegular
            bundledTypefaceCache[BundledTypefaceKey(spec, null)]
        }
        name.startsWith(SYSTEM_FONT_PREFIX) -> {
            val familyName = name.removePrefix(SYSTEM_FONT_PREFIX).trim()
            if (familyName.isEmpty()) null else synchronized(systemTypefaceCache) {
                systemTypefaceCache[SystemTypefaceKey(familyName, clampedWeight)]
            }
        }
        else -> null
    }
}

internal fun loadCustomTypeface(context: Context, name: String): Typeface? =
    resolveCustomTypeface(context, name, weight = 400)

/**
 * Loads a Canvas/View [Typeface] for [name] at the requested optical [weight].
 * Uses file-mmapped, cached variable-axis `wght` settings when available (OPPO Sans & variable
 * imported `.font` files) and pairs `lxgw_wenkai_regular` / `lxgw_wenkai_medium` for WenKai.
 */
fun resolveCustomTypeface(context: Context, name: String, weight: Int = 400): Typeface? {
    val clampedWeight = weight.coerceIn(100, 900)
    return when {
        name.isBlank() -> null
        name == BUILT_IN_OPPO_FONT -> loadBundledResourceTypeface(context, BundledFontSpec.OppoSans, clampedWeight)
        name == BUILT_IN_WENKAI_FONT -> {
            val spec = if (clampedWeight >= 480) BundledFontSpec.WenkaiMedium else BundledFontSpec.WenkaiRegular
            loadBundledResourceTypeface(context, spec, variableWeight = null)
        }
        name.startsWith(SYSTEM_FONT_PREFIX) -> name.removePrefix(SYSTEM_FONT_PREFIX).trim()
            .takeIf { it.isNotBlank() }?.let { familyName ->
                val cacheKey = SystemTypefaceKey(familyName, clampedWeight)
                synchronized(systemTypefaceCache) { systemTypefaceCache[cacheKey] }
                    ?: loadSystemTypeface(familyName, clampedWeight).also { loaded ->
                        synchronized(systemTypefaceCache) { systemTypefaceCache[cacheKey] = loaded }
                    }
            }
        else -> fontFile(context, name)?.takeIf { it.isFile }?.let { file ->
            val cacheKey = ImportedTypefaceKey(file.absolutePath, file.lastModified(), file.length(), clampedWeight)
            synchronized(importedTypefaceCache) { importedTypefaceCache[cacheKey] }?.let { return it }
            val built = try {
                val isVariable = hasVariableWeightAxis(file)
                val builder = Typeface.Builder(file)
                if (isVariable) {
                    builder.setFontVariationSettings("'wght' $clampedWeight")
                }
                val created = builder.build()
                if (created != null && !isVariable && clampedWeight != 400) {
                    if (Build.VERSION.SDK_INT >= 28) {
                        Typeface.create(created, clampedWeight, false)
                    } else if (clampedWeight >= 500) {
                        Typeface.create(created, Typeface.BOLD)
                    } else {
                        created
                    }
                } else {
                    created
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (built != null) {
                synchronized(importedTypefaceCache) { importedTypefaceCache[cacheKey] = built }
            }
            built
        }
    }
}

internal fun loadBundledResourceTypeface(
    context: Context,
    spec: BundledFontSpec,
    variableWeight: Int? = null,
): Typeface? {
    val normalizedWeight = variableWeight?.coerceIn(100, 900)
    val key = BundledTypefaceKey(spec, normalizedWeight)
    bundledTypefaceCache[key]?.let { return it }

    val appContext = context.applicationContext
    val lock = bundledSpecLocks.getValue(spec)
    return synchronized(lock) {
        bundledTypefaceCache[key]?.let { return@synchronized it }

        val fromFile = loadBundledTypefaceFromExtractedFile(appContext, spec, normalizedWeight)
        val resolved = fromFile ?: loadBundledTypefaceFromResourcesFallback(appContext, spec, normalizedWeight)
        if (resolved != null) {
            bundledTypefaceCache[key] = resolved
        }
        resolved
    }
}

private fun loadBundledTypefaceFromExtractedFile(
    appContext: Context,
    spec: BundledFontSpec,
    variableWeight: Int?,
): Typeface? {
    val file = ensureBundledFontFile(appContext, spec) ?: return null
    buildBundledTypefaceFromFile(spec, file, variableWeight)?.let { return it }

    // If an on-disk cached font file was corrupted or truncated externally, re-extract once.
    bundledFileCache.remove(spec)
    bundledMappedBufferCache.remove(spec)
    if (Build.VERSION.SDK_INT >= 31) BundledFontApi31.evict(spec)
    file.delete()
    val refreshed = ensureBundledFontFile(appContext, spec) ?: return null
    return buildBundledTypefaceFromFile(spec, refreshed, variableWeight)
}

private fun ensureBundledFontFile(appContext: Context, spec: BundledFontSpec): File? {
    bundledFileCache[spec]?.takeIf { it.isFile && it.length() >= MIN_VALID_BUNDLED_FONT_BYTES }?.let { return it }
    return try {
        val dir = File(appContext.noBackupFilesDir, "bundled-fonts")
        val extracted = extractBundledFontToDirectory(
            directory = dir,
            filePrefix = spec.filePrefix,
            versionStamp = appVersionStamp(appContext),
            openStream = { openBundledFontStream(appContext, spec) },
        )
        bundledFileCache[spec] = extracted
        extracted
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

@SuppressLint("ResourceType")
private fun openBundledFontStream(appContext: Context, spec: BundledFontSpec): InputStream =
    appContext.resources.openRawResource(spec.resId)

@Suppress("DEPRECATION")
private fun appVersionStamp(appContext: Context): String {
    cachedAppVersionStamp?.let { return it }
    val computed = runCatching {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        "${versionCode}_${info.lastUpdateTime}"
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: runCatching {
        val apk = File(appContext.applicationInfo.sourceDir)
        if (apk.isFile) "${apk.length()}_${apk.lastModified()}" else null
    }.getOrNull() ?: "v1"
    cachedAppVersionStamp = computed
    return computed
}

/**
 * Extracts a compressed APK font resource to a versioned file using a bounded 64 KB streaming
 * buffer, commits atomically via rename, and prunes older versions for the same [filePrefix].
 */
internal fun extractBundledFontToDirectory(
    directory: File,
    filePrefix: String,
    versionStamp: String,
    openStream: () -> InputStream,
): File {
    val targetName = "${filePrefix}_${versionStamp}.ttf"
    val target = File(directory, targetName)
    if (target.isFile && target.length() >= MIN_VALID_BUNDLED_FONT_BYTES) {
        return target
    }
    check(directory.isDirectory || directory.mkdirs()) { "Unable to create bundled font directory" }
    val temp = File(directory, "${filePrefix}_${versionStamp}.${UUID.randomUUID()}.part")
    try {
        var total = 0L
        openStream().use { input ->
            temp.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    total += read
                }
                output.flush()
            }
        }
        check(total >= MIN_VALID_BUNDLED_FONT_BYTES) { "Extracted font resource is unexpectedly small: $total bytes" }
        if (!temp.renameTo(target)) {
            if (!(target.isFile && target.length() >= MIN_VALID_BUNDLED_FONT_BYTES)) {
                error("Failed to commit extracted font $targetName")
            }
        }
        pruneStaleBundledFontFiles(directory, filePrefix, keepFileName = targetName)
        return target
    } finally {
        if (temp.exists()) temp.delete()
    }
}

internal fun pruneStaleBundledFontFiles(
    directory: File,
    filePrefix: String,
    keepFileName: String,
) {
    val prefix = "${filePrefix}_"
    directory.listFiles().orEmpty().forEach { entry ->
        val name = entry.name
        if (entry.isFile && name.startsWith(prefix) && name != keepFileName) {
            entry.delete()
        }
    }
}

private fun mapFileReadOnly(file: File): ByteBuffer? = try {
    FileInputStream(file).use { stream ->
        val channel = stream.channel
        channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Throwable) {
    null
}

private fun buildBundledTypefaceFromFile(spec: BundledFontSpec, file: File, variableWeight: Int?): Typeface? {
    if (Build.VERSION.SDK_INT >= 31) {
        BundledFontApi31.build(spec, file, variableWeight)?.let { return it }
    }
    if (Build.VERSION.SDK_INT >= 29) {
        BundledFontApi29.build(spec, file, variableWeight)?.let { return it }
    }
    return try {
        val builder = Typeface.Builder(file)
        if (variableWeight != null) {
            builder.setWeight(variableWeight)
            builder.setFontVariationSettings("'wght' $variableWeight")
        }
        builder.build()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

@RequiresApi(31)
private object BundledFontApi31 {
    private val baseFonts = ConcurrentHashMap<BundledFontSpec, PlatformFont>()

    fun evict(spec: BundledFontSpec) {
        baseFonts.remove(spec)
    }

    fun build(spec: BundledFontSpec, file: File, variableWeight: Int?): Typeface? = try {
        val base = baseFonts[spec] ?: PlatformFont.Builder(file).build().also { baseFonts[spec] = it }
        val font = if (variableWeight != null) {
            PlatformFont.Builder(base)
                .setWeight(variableWeight)
                .setFontVariationSettings("'wght' $variableWeight")
                .build()
        } else {
            base
        }
        Typeface.CustomFallbackBuilder(PlatformFontFamily.Builder(font).build())
            .setSystemFallback("sans-serif")
            .build()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

@RequiresApi(29)
private object BundledFontApi29 {
    fun build(spec: BundledFontSpec, file: File, variableWeight: Int?): Typeface? = try {
        val mapped = bundledMappedBufferCache[spec] ?: mapFileReadOnly(file)?.also {
            bundledMappedBufferCache[spec] = it
        }
        val builder = if (mapped != null) {
            PlatformFont.Builder(mapped.asReadOnlyBuffer())
        } else {
            PlatformFont.Builder(file)
        }
        if (variableWeight != null) {
            builder.setWeight(variableWeight)
            builder.setFontVariationSettings("'wght' $variableWeight")
        }
        val font = builder.build()
        Typeface.CustomFallbackBuilder(PlatformFontFamily.Builder(font).build())
            .setSystemFallback("sans-serif")
            .build()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

/** Last-resort fallback when app storage cannot accept an extracted font file (e.g. disk full). */
private fun loadBundledTypefaceFromResourcesFallback(
    appContext: Context,
    spec: BundledFontSpec,
    variableWeight: Int?,
): Typeface? {
    if (variableWeight != null && Build.VERSION.SDK_INT >= 29) {
        val custom = try {
            val font = PlatformFont.Builder(appContext.resources, spec.resId)
                .setWeight(variableWeight)
                .setFontVariationSettings("'wght' $variableWeight")
                .build()
            Typeface.CustomFallbackBuilder(PlatformFontFamily.Builder(font).build())
                .setSystemFallback("sans-serif")
                .build()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (custom != null) return custom
    }
    return try {
        val base = ResourcesCompat.getFont(appContext, spec.resId) ?: return null
        when {
            variableWeight != null && Build.VERSION.SDK_INT >= 28 && variableWeight != 400 ->
                Typeface.create(base, variableWeight, false)
            variableWeight != null && Build.VERSION.SDK_INT < 28 && variableWeight >= 500 ->
                Typeface.create(base, Typeface.BOLD)
            else -> base
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

@OptIn(ExperimentalTextApi::class)
internal fun resolveAppearanceFontSync(
    context: Context,
    name: String,
    loadCanvasTypeface: Boolean = true,
): ResolvedAppearanceFont = when {
    name.isBlank() -> ResolvedAppearanceFont.System
    name == BUILT_IN_OPPO_FONT -> ResolvedAppearanceFont(
        fontFamily = OppoSansFontFamily,
        typeface = if (loadCanvasTypeface) resolveCustomTypeface(context, name, weight = 400) else null,
        profile = FontOpticalProfile.OPPO_SANS_VAR,
    )
    name == BUILT_IN_WENKAI_FONT -> ResolvedAppearanceFont(
        fontFamily = WenkaiFontFamily,
        typeface = if (loadCanvasTypeface) resolveCustomTypeface(context, name, weight = 400) else null,
        profile = FontOpticalProfile.WENKAI,
    )
    name.startsWith(SYSTEM_FONT_PREFIX) -> {
        val familyName = name.removePrefix(SYSTEM_FONT_PREFIX).trim()
        if (familyName.isEmpty()) ResolvedAppearanceFont.System
        else {
            val (family, isVariable) = loadSystemFontBundle(familyName)
            ResolvedAppearanceFont(
                fontFamily = family,
                typeface = if (loadCanvasTypeface) resolveCustomTypeface(context, name, weight = 400) else null,
                profile = if (isVariable) FontOpticalProfile.IMPORTED_VAR else FontOpticalProfile.SYSTEM,
            )
        }
    }
    else -> {
        val file = fontFile(context, name)?.takeIf { it.isFile }
        if (file == null) {
            ResolvedAppearanceFont.System
        } else {
            val cacheKey = ImportedFontKey(file.absolutePath, file.lastModified(), file.length())
            val cached = synchronized(importedAppearanceCache) { importedAppearanceCache[cacheKey] }
            if (cached != null && (!loadCanvasTypeface || cached.typeface != null)) {
                cached
            } else {
                val isVariable = hasVariableWeightAxis(file)
                val fontFamily = cached?.fontFamily ?: if (isVariable) {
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
                val typeface = if (loadCanvasTypeface) {
                    cached?.typeface ?: resolveCustomTypeface(context, name, weight = 400)
                } else {
                    cached?.typeface
                }
                val resolved = ResolvedAppearanceFont(
                    fontFamily = fontFamily ?: typeface?.let(::FontFamily),
                    typeface = typeface,
                    profile = if (isVariable) FontOpticalProfile.IMPORTED_VAR else FontOpticalProfile.IMPORTED_STATIC,
                )
                synchronized(importedAppearanceCache) { importedAppearanceCache[cacheKey] = resolved }
                resolved
            }
        }
    }
}

/**
 * Resolves [name] asynchronously on `Dispatchers.IO` while keeping the previously active font
 * displayed until its replacement is ready (zero-FOUT / zero default-font flash).
 *
 * Pass [loadCanvasTypeface] = `false` for Compose-only preview surfaces so Canvas [Typeface]
 * instances are not eagerly loaded when only [ResolvedAppearanceFont.fontFamily] is rendered.
 */
@Composable
fun rememberAppearanceFont(
    name: String,
    loadCanvasTypeface: Boolean = true,
): ResolvedAppearanceFont {
    val context = LocalContext.current
    val initial = when (name) {
        "" -> ResolvedAppearanceFont.System
        BUILT_IN_OPPO_FONT -> ResolvedAppearanceFont(
            fontFamily = OppoSansFontFamily,
            typeface = if (loadCanvasTypeface) cachedCustomTypeface(name, weight = 400) else null,
            profile = FontOpticalProfile.OPPO_SANS_VAR,
        )
        BUILT_IN_WENKAI_FONT -> ResolvedAppearanceFont(
            fontFamily = WenkaiFontFamily,
            typeface = if (loadCanvasTypeface) cachedCustomTypeface(name, weight = 400) else null,
            profile = FontOpticalProfile.WENKAI,
        )
        else -> ResolvedAppearanceFont.System
    }
    val resolved by produceState(
        initialValue = initial,
        key1 = context,
        key2 = name,
        key3 = loadCanvasTypeface,
    ) {
        if (name.isBlank()) {
            value = ResolvedAppearanceFont.System
            return@produceState
        }
        if ((name == BUILT_IN_OPPO_FONT || name == BUILT_IN_WENKAI_FONT) &&
            (!loadCanvasTypeface || initial.typeface != null)
        ) {
            value = initial
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            resolveAppearanceFontSync(context, name, loadCanvasTypeface = loadCanvasTypeface)
        }
    }
    return resolved
}

@Composable
fun rememberCustomTypeface(name: String): Typeface? = rememberAppearanceFont(name, loadCanvasTypeface = true).typeface

@Composable
fun rememberCustomFont(name: String): FontFamily? = rememberAppearanceFont(name, loadCanvasTypeface = false).fontFamily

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
    fontFile(context, name)?.let { file ->
        val path = file.absolutePath
        synchronized(importedTypefaceCache) {
            importedTypefaceCache.entries.removeAll { it.key.path == path }
        }
        synchronized(importedAppearanceCache) {
            importedAppearanceCache.entries.removeAll { it.key.path == path }
        }
        file.delete()
        File(file.parentFile, "$name.name").delete()
    }
}
