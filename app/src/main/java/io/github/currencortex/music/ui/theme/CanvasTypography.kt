package io.github.currencortex.music.ui.theme

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils

/**
 * Pure typography specification for non-Compose Android Canvas / [StaticLayout] surfaces
 * (Share Posters, Listening Wall, Room Share Cards, Record Shelf, Launch Renderers).
 */
data class CanvasTypographySpec(
    val weight: Int,
    val letterSpacingEm: Float,
    val lineSpacingMultiplier: Float,
    val fontFeatureSettings: String,
    val breakStrategy: Int,
    val monospace: Boolean = false,
)

/**
 * Semantic roles for Android Canvas and [StaticLayout] text rendering, implementing the
 * tracking, leading, balanced/high-quality wrapping, inline-mono scaling, and tabular-numeral
 * rules from `typography_spec.md` §3.6B.
 */
enum class CanvasTextRole(val spec: CanvasTypographySpec) {
    POSTER_BRAND(
        CanvasTypographySpec(
            weight = 600,
            letterSpacingEm = -0.02f,
            lineSpacingMultiplier = 1.15f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_BALANCED,
        ),
    ),
    POSTER_OVERLINE(
        CanvasTypographySpec(
            weight = 500,
            letterSpacingEm = 0.10f,
            lineSpacingMultiplier = 1.25f,
            fontFeatureSettings = "tnum, lnum, kern",
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE,
        ),
    ),
    POSTER_TITLE(
        CanvasTypographySpec(
            weight = 600,
            letterSpacingEm = -0.025f,
            lineSpacingMultiplier = 1.18f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_BALANCED,
        ),
    ),
    POSTER_ARTIST(
        CanvasTypographySpec(
            weight = 400,
            letterSpacingEm = -0.005f,
            lineSpacingMultiplier = 1.30f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY,
        ),
    ),
    POSTER_LYRIC(
        CanvasTypographySpec(
            weight = 500,
            letterSpacingEm = -0.015f,
            lineSpacingMultiplier = 1.32f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY,
        ),
    ),
    POSTER_CREDITS_TITLE(
        CanvasTypographySpec(
            weight = 600,
            letterSpacingEm = -0.015f,
            lineSpacingMultiplier = 1.25f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_BALANCED,
        ),
    ),
    POSTER_CREDITS_SUBTITLE(
        CanvasTypographySpec(
            weight = 400,
            letterSpacingEm = 0f,
            lineSpacingMultiplier = 1.32f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY,
        ),
    ),
    POSTER_BODY(
        CanvasTypographySpec(
            weight = 400,
            letterSpacingEm = 0f,
            lineSpacingMultiplier = 1.45f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY,
        ),
    ),
    POSTER_MONO(
        CanvasTypographySpec(
            weight = 400,
            letterSpacingEm = 0f,
            lineSpacingMultiplier = 1.35f,
            fontFeatureSettings = "tnum, lnum",
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE,
            monospace = true,
        ),
    ),
    WALL_HERO(
        CanvasTypographySpec(
            weight = 600,
            letterSpacingEm = -0.02f,
            lineSpacingMultiplier = 1.12f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_BALANCED,
        ),
    ),
    WALL_BADGE(
        CanvasTypographySpec(
            weight = 600,
            letterSpacingEm = 0.06f,
            lineSpacingMultiplier = 1.20f,
            fontFeatureSettings = "tnum, lnum, kern",
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE,
        ),
    ),
    SPINE_DISPLAY(
        CanvasTypographySpec(
            weight = 600,
            letterSpacingEm = -0.015f,
            lineSpacingMultiplier = 1.18f,
            fontFeatureSettings = "kern",
            breakStrategy = Layout.BREAK_STRATEGY_BALANCED,
        ),
    ),
    NUMERIC_STAT(
        CanvasTypographySpec(
            weight = 600,
            letterSpacingEm = -0.02f,
            lineSpacingMultiplier = 1.15f,
            fontFeatureSettings = "tnum, lnum, kern",
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE,
        ),
    );
}

object CanvasTypography {
    /** Monospace visual parity ratio relative to surrounding proportional text (cuvii InlineCodePairingFigure). */
    const val INLINE_MONO_SCALE: Float = 0.85f

    /** Computes an optically paired inline monospace size from the surrounding proportional body size. */
    fun inlineMonoSizePx(bodySizePx: Float): Float = bodySizePx * INLINE_MONO_SCALE

    internal fun preApi28Style(
        weight: Int,
        hasCustomBase: Boolean,
        monospace: Boolean = false,
    ): Int {
        val clamped = weight.coerceIn(100, 900)
        return when {
            monospace -> if (clamped >= 600) Typeface.BOLD else Typeface.NORMAL
            hasCustomBase -> if (clamped >= 500) Typeface.BOLD else Typeface.NORMAL
            else -> if (clamped >= 650) Typeface.BOLD else Typeface.NORMAL
        }
    }

    internal fun usesPreApi28SystemMedium(
        weight: Int,
        hasCustomBase: Boolean,
        monospace: Boolean = false,
    ): Boolean = !monospace && !hasCustomBase && weight.coerceIn(100, 900) in 500..649

    /**
     * Resolves an Android [Typeface] at [weight] without resorting to harsh synthetic bold where
     * API 28+ weight creation or `sans-serif-medium` is available, while preserving medium/semibold
     * hierarchy on API 26–27 for custom [base] families.
     */
    fun resolveTypeface(
        base: Typeface? = null,
        weight: Int = 400,
        monospace: Boolean = false,
    ): Typeface {
        val clamped = weight.coerceIn(100, 900)
        if (monospace) {
            val mono = base ?: Typeface.MONOSPACE
            return if (Build.VERSION.SDK_INT >= 28) {
                Typeface.create(mono, clamped, false)
            } else {
                Typeface.create(mono, preApi28Style(clamped, hasCustomBase = base != null, monospace = true))
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            return Typeface.create(base ?: Typeface.DEFAULT, clamped, false)
        }
        return if (base != null) {
            Typeface.create(base, preApi28Style(clamped, hasCustomBase = true))
        } else if (usesPreApi28SystemMedium(clamped, hasCustomBase = false)) {
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
        } else {
            Typeface.create(Typeface.DEFAULT, preApi28Style(clamped, hasCustomBase = false))
        }
    }

    /** Creates a calibrated [TextPaint] configured for [role]. */
    fun createTextPaint(
        sizePx: Float,
        color: Int,
        role: CanvasTextRole,
        baseTypeface: Typeface? = null,
        weightOverride: Int? = null,
        letterSpacingOverride: Float? = null,
        tabularNumbers: Boolean = false,
        wenkaiPunctuation: Boolean = false,
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).applyMusicCanvasTypography(
        sizePx = sizePx,
        color = color,
        role = role,
        baseTypeface = baseTypeface,
        weightOverride = weightOverride,
        letterSpacingOverride = letterSpacingOverride,
        tabularNumbers = tabularNumbers,
        wenkaiPunctuation = wenkaiPunctuation,
    )

    /** Builds a [StaticLayout] with `includePad = false`, role break strategy, and relative leading. */
    fun buildStaticLayout(
        text: CharSequence,
        paint: TextPaint,
        widthPx: Int,
        role: CanvasTextRole,
        maxLines: Int = Int.MAX_VALUE,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
        ellipsize: TextUtils.TruncateAt? = TextUtils.TruncateAt.END,
        lineSpacingMultiplier: Float = role.spec.lineSpacingMultiplier,
    ): StaticLayout {
        val safeWidth = widthPx.coerceAtLeast(1)
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, safeWidth)
            .setAlignment(alignment)
            .setIncludePad(false)
            .setLineSpacing(0f, lineSpacingMultiplier)
            .setBreakStrategy(role.spec.breakStrategy)
            .setMaxLines(maxLines.coerceAtLeast(1))
        if (ellipsize != null) builder.setEllipsize(ellipsize)
        return builder.build()
    }
}

/** Applies calibrated size, weight, optical tracking, and OpenType features to any Android [Paint]. */
fun Paint.applyMusicCanvasTypography(
    sizePx: Float,
    color: Int,
    role: CanvasTextRole,
    baseTypeface: Typeface? = null,
    weightOverride: Int? = null,
    letterSpacingOverride: Float? = null,
    tabularNumbers: Boolean = false,
    wenkaiPunctuation: Boolean = false,
): Paint {
    val spec = role.spec
    isAntiAlias = true
    textSize = sizePx
    this.color = color
    typeface = CanvasTypography.resolveTypeface(
        base = baseTypeface,
        weight = weightOverride ?: spec.weight,
        monospace = spec.monospace,
    )
    letterSpacing = letterSpacingOverride ?: spec.letterSpacingEm
    fontFeatureSettings = buildCanvasFeatureString(
        baseFeatures = spec.fontFeatureSettings,
        tabularNumbers = tabularNumbers,
        wenkaiPunctuation = wenkaiPunctuation,
    )
    return this
}

/** Typed overload returning [TextPaint] directly for [StaticLayout] builders. */
fun TextPaint.applyMusicCanvasTypography(
    sizePx: Float,
    color: Int,
    role: CanvasTextRole,
    baseTypeface: Typeface? = null,
    weightOverride: Int? = null,
    letterSpacingOverride: Float? = null,
    tabularNumbers: Boolean = false,
    wenkaiPunctuation: Boolean = false,
): TextPaint {
    (this as Paint).applyMusicCanvasTypography(
        sizePx = sizePx,
        color = color,
        role = role,
        baseTypeface = baseTypeface,
        weightOverride = weightOverride,
        letterSpacingOverride = letterSpacingOverride,
        tabularNumbers = tabularNumbers,
        wenkaiPunctuation = wenkaiPunctuation,
    )
    return this
}

internal fun buildCanvasFeatureString(
    baseFeatures: String,
    tabularNumbers: Boolean = false,
    wenkaiPunctuation: Boolean = false,
): String {
    val tokens = baseFeatures.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
    if (tabularNumbers) {
        if ("tnum" !in tokens) tokens.add(0, "tnum")
        if ("lnum" !in tokens) tokens.add(1.coerceAtMost(tokens.size), "lnum")
    }
    if (wenkaiPunctuation && "chws" !in tokens) {
        tokens.add("chws")
    }
    return tokens.joinToString(", ")
}
