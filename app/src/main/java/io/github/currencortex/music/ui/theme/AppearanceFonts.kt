// SPDX-License-Identifier: GPL-3.0-only
// Android family discovery/sorting adapted from upstream lib/common/system_fonts.dart.
package io.github.currencortex.music.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Xml
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import java.io.File
import java.util.Locale
import org.xmlpull.v1.XmlPullParser
import kotlin.math.abs

internal const val SYSTEM_FONT_PREFIX = "system:"
internal const val BUILT_IN_OPPO_FONT = "builtin:oppo-sans"
internal const val BUILT_IN_WENKAI_FONT = "builtin:wenkai"
internal data class AppearanceFont(val key: String, val label: String)
private val importedFontName = Regex("[0-9a-f-]{36}\\.font")

private data class SystemFontFile(val file: File, val weight: Int, val italic: Boolean, val index: Int)

private val systemFontFamilies: Map<String, List<SystemFontFile>> by lazy {
    runCatching {
        File("/system/etc/fonts.xml").inputStream().use { input ->
            val xml = Xml.newPullParser().apply { setInput(input, null) }
            buildMap<String, List<SystemFontFile>> {
                var family: String? = null
                var inFont = false
                var weight = 400
                var italic = false
                var index = 0
                val files = mutableListOf<SystemFontFile>()
                while (xml.eventType != XmlPullParser.END_DOCUMENT) {
                    when (xml.eventType) {
                        XmlPullParser.START_TAG -> when (xml.name) {
                            "family" -> { family = xml.getAttributeValue(null, "name"); files.clear() }
                            "font" -> {
                                inFont = true
                                weight = xml.getAttributeValue(null, "weight")?.toIntOrNull() ?: 400
                                italic = xml.getAttributeValue(null, "style") == "italic"
                                index = xml.getAttributeValue(null, "index")?.toIntOrNull() ?: 0
                            }
                        }
                        XmlPullParser.TEXT -> if (inFont && family != null) {
                            val name = xml.text.trim()
                            if (name.isNotEmpty()) {
                                val file = if (name.startsWith('/')) File(name) else File("/system/fonts", name)
                                if (file.isFile) files += SystemFontFile(file, weight, italic, index)
                            }
                        }
                        XmlPullParser.END_TAG -> when (xml.name) {
                            "font" -> inFont = false
                            "family" -> {
                                family?.let { name ->
                                    // Retain all parsed upright weights (plus italic fallback if no upright exists)
                                    // so multi-weight system families resolve genuine Regular/Medium/Bold files.
                                    val upright = files.filterNot { it.italic }
                                    val retained = (upright.ifEmpty { files })
                                        .sortedBy { it.weight }
                                        .distinctBy { it.weight }
                                    put(name, retained)
                                }
                                family = null
                            }
                        }
                    }
                    xml.next()
                }
            }
        }
    }.getOrDefault(emptyMap()).ifEmpty {
        listOf("sans-serif", "sans-serif-condensed", "serif", "monospace", "casual", "cursive")
            .associateWith { emptyList() }
    }
}

/** Named families only, matching upstream's list rather than exposing font-file names. */
internal fun installedFontFamilies(): List<AppearanceFont> = systemFontFamilies.keys
    .map(String::trim).filter { it.isNotEmpty() && !it.startsWith('.') }
    .distinctBy { it.lowercase(Locale.ROOT) }.sortedBy { it.lowercase(Locale.ROOT) }
    .map { AppearanceFont(SYSTEM_FONT_PREFIX + it, it) }

internal fun loadSystemTypeface(family: String): Typeface = loadSystemTypeface(family, weight = 400)

internal fun loadSystemTypeface(family: String, weight: Int): Typeface {
    // Loading the file keeps OEM font substitution from flattening all family previews.
    val entries = systemFontFamilies[family].orEmpty()
    val source = entries.minByOrNull { abs(it.weight - weight) + if (it.italic) 1000 else 0 }
    if (source != null) {
        val loaded = runCatching {
            val builder = Typeface.Builder(source.file)
                .setTtcIndex(source.index)
                .setWeight(source.weight)
                .setItalic(source.italic)
            if (hasVariableWeightAxis(source.file)) {
                builder.setFontVariationSettings("'wght' ${weight.coerceIn(100, 900)}")
            }
            builder.build()
        }.getOrNull()
        if (loaded != null) return loaded
    }
    val base = Typeface.create(family, Typeface.NORMAL)
    return if (Build.VERSION.SDK_INT >= 28) Typeface.create(base, weight.coerceIn(100, 900), false) else base
}

/** Builds a multi-weight (or variable `wght`) Compose [FontFamily] for a named system family. */
internal fun loadSystemFontFamily(family: String): FontFamily? = loadSystemFontBundle(family).first

@OptIn(ExperimentalTextApi::class)
internal fun loadSystemFontBundle(family: String): Pair<FontFamily?, Boolean> {
    val entries = systemFontFamilies[family].orEmpty()
    val plainFiles = entries.filter { it.index == 0 && it.file.isFile }
    if (plainFiles.size == 1 && hasVariableWeightAxis(plainFiles[0].file)) {
        val file = plainFiles[0].file
        val variableFamily = runCatching {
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
        if (variableFamily != null) return variableFamily to true
    }
    if (plainFiles.isNotEmpty()) {
        val fonts = runCatching {
            plainFiles.map { entry ->
                Font(
                    file = entry.file,
                    weight = FontWeight(entry.weight.coerceIn(1, 1000)),
                    style = if (entry.italic) FontStyle.Italic else FontStyle.Normal,
                )
            }
        }.getOrNull()
        if (!fonts.isNullOrEmpty()) return FontFamily(fonts) to false
    }
    return runCatching { FontFamily(loadSystemTypeface(family)) }.getOrNull() to false
}

/** A separate catalog prevents appearance imports from taking ownership of lyric font files. */
internal fun importedAppearanceFonts(context: Context, selected: String = ""): List<AppearanceFont> {
    val directory = File(context.filesDir, "custom-fonts")
    if (importedFontName.matches(selected) && File(directory, selected).isFile) {
        val marker = File(directory, "$selected.name")
        if (!marker.exists()) marker.writeText("导入字体") // Preserve the previously selected legacy import.
    }
    return directory.listFiles().orEmpty().mapNotNull { marker ->
        val key = marker.name.removeSuffix(".name")
        if (!marker.name.endsWith(".name") || !importedFontName.matches(key) || !File(directory, key).isFile) null
        else AppearanceFont(key, runCatching { marker.readText().take(128) }.getOrDefault("导入字体"))
    }.sortedWith(compareBy({ it.label.lowercase(Locale.ROOT) }, { it.key }))
}

internal fun importAppearanceFont(context: Context, uri: Uri): AppearanceFont {
    val displayName = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()
    val label = displayName.substringBeforeLast('.', displayName).filterNot(Char::isISOControl)
        .take(128).ifBlank { "导入字体" }
    val key = importCustomFont(context, uri)
    try {
        File(context.filesDir, "custom-fonts/$key.name").writeText(label)
    } catch (error: Exception) { deleteCustomFont(context, key); throw error }
    return AppearanceFont(key, label)
}

internal fun appearanceFontLabel(context: Context, key: String): String = when {
    key.isBlank() -> "默认"
    key == BUILT_IN_OPPO_FONT -> "OPPO Sans"
    key == BUILT_IN_WENKAI_FONT -> "霞鹜文楷"
    key.startsWith(SYSTEM_FONT_PREFIX) -> key.removePrefix(SYSTEM_FONT_PREFIX)
    else -> importedAppearanceFonts(context, key).firstOrNull { it.key == key }?.label ?: "导入字体"
}
