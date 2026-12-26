// SPDX-License-Identifier: GPL-3.0-only
// upstream lib/ui/color.dart @ 7fd417fb9a9a277c6a9339a8ac87f907df7c25f7,
// mapped from Material color roles to COUI 17 color roles.
package io.github.currencortex.music.ui.theme

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.hct.Hct
import io.github.currencortex.music.data.settings.AppearanceSettings
import io.github.currencortex.music.data.settings.ThemeColorStyle
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.ColorSchemeMode
import io.github.suqi8.coui.kmp.theme.Colors
import io.github.suqi8.coui.kmp.theme.DarkStyle
import io.github.suqi8.coui.kmp.theme.ThemeController
import io.github.suqi8.coui.kmp.theme.ThemePaletteStyle
import io.github.suqi8.coui.kmp.theme.darkColorScheme
import io.github.suqi8.coui.kmp.theme.lightColorScheme
import kotlin.math.min

internal data class DarkSurfacePalette(
    val page: Color,
    val card: Color,
    val block: Color,
    val inset: Color,
)

/**
 * Resolves CurrentMusic's dark surface hierarchy for the active ColorOS [DarkStyle].
 * Pure black always stays #000000; standard dark follows ColorOS Medium / Gentle lightness
 * and composites opaque card tiers over the lifted page so cards never fall darker than the
 * page while bottom sheets and bars remain opaque.
 */
internal fun resolveDarkSurfacePalette(
    pureBlack: Boolean,
    darkStyle: DarkStyle?,
): DarkSurfacePalette {
    if (pureBlack) {
        return DarkSurfacePalette(
            page = Color.Black,
            card = Color(0xFF1B1C1D),
            block = Color(0xFF242526),
            inset = Color(0xFF2B2C2D),
        )
    }
    val page = when (darkStyle) {
        DarkStyle.Medium -> Color(0xFF171717) // CIE L* = 8 (ColorOS 适中)
        DarkStyle.Gentle -> Color(0xFF303030) // CIE L* = 20 (ColorOS 柔和)
        DarkStyle.Enhanced, null -> return DarkSurfacePalette(
            page = Color(0xFF0F1011),
            card = Color(0xFF1B1C1D),
            block = Color(0xFF242526),
            inset = Color(0xFF2B2C2D),
        )
    }
    return DarkSurfacePalette(
        page = page,
        card = Color(0x1AFFFFFF).compositeOver(page),
        block = Color(0x22FFFFFF).compositeOver(page),
        inset = Color(0x2AFFFFFF).compositeOver(page),
    )
}

@Composable internal fun rememberAppearanceColors(
    settings: AppearanceSettings,
    dark: Boolean,
    darkStyle: DarkStyle? = if (settings.pureBlack) DarkStyle.Enhanced else COUITheme.systemDarkStyle,
): Colors {
    val dynamic = settings.monet && Build.VERSION.SDK_INT >= 31
    val style = when (settings.colorStyle) {
        ThemeColorStyle.VIVID, ThemeColorStyle.TINTED -> ThemePaletteStyle.Content
        ThemeColorStyle.SOFT -> ThemePaletteStyle.TonalSpot
        ThemeColorStyle.MONOCHROME -> ThemePaletteStyle.Monochrome
    }
    val effectiveDarkStyle = if (settings.pureBlack) DarkStyle.Enhanced else darkStyle
    val controller = remember(dark, dynamic, settings.primaryColor, style, effectiveDarkStyle) {
        ThemeController(
            colorSchemeMode = when {
                dynamic && dark -> ColorSchemeMode.MonetDark
                dynamic -> ColorSchemeMode.MonetLight
                dark -> ColorSchemeMode.Dark
                else -> ColorSchemeMode.Light
            },
            lightColors = lightColorScheme(),
            darkColors = darkColorScheme(),
            keyColor = if (dynamic) null else Color(settings.primaryColor),
            paletteStyle = style,
            darkStyle = effectiveDarkStyle,
        )
    }
    val base = controller.currentColors()
    return remember(base, settings.primaryColor, settings.colorStyle, settings.pureBlack, dynamic, dark, effectiveDarkStyle) {
        val seed = Hct.fromInt(if (dynamic) base.primary.toArgb() else settings.primaryColor.toInt())
        val colorful = settings.colorStyle in listOf(ThemeColorStyle.VIVID, ThemeColorStyle.TINTED)
        fun tone(hue: Double, chroma: Double, value: Double) =
            Color(Hct.from(hue, chroma, value.coerceIn(0.0, 100.0)).toInt())
        val accentTone = if (dark) (seed.tone + 3).coerceIn(50.0, 75.0) else seed.tone.coerceIn(35.0, 60.0)
        val primary = if (colorful) tone(seed.hue, seed.chroma, accentTone) else base.primary
        val onPrimary = if (colorful) {
            if (accentTone <= 60) Color.White else tone(seed.hue, seed.chroma, 10.0)
        } else base.onPrimary
        val darkSurfaces = if (dark) resolveDarkSurfacePalette(settings.pureBlack, effectiveDarkStyle) else null
        val page = darkSurfaces?.page ?: Color(0xFFF2F5F7)
        val card = darkSurfaces?.card ?: Color.White
        val block = darkSurfaces?.block ?: Color(0xFFF7F9FA)
        val inset = darkSurfaces?.inset ?: Color(0xFFE8EDF0)
        val container = tone(seed.hue, min(seed.chroma, 48.0), if (dark) 30.0 else 90.0)
        val label = if (dark) Color(0xFFF5F5F5) else Color(0xFF191B1C)
        val tint = container.copy(alpha = if (dark) .25f else .15f)
        base.copy(
            primary = primary,
            onPrimary = onPrimary,
            primaryText = tone(seed.hue, min(seed.chroma, 48.0), if (dark) 90.0 else 30.0),
            labelTheme = primary,
            link = primary,
            // Keep disabled button fills opaque (like COUI's secondaryButton) so COUI 2.2.0's
            // ColorDodge framework edge-light shader never composites a black ring over translucent pixels.
            disable = primary.copy(alpha = .35f).compositeOver(card),
            disabledSecondaryButton = base.disabledSecondaryButton.compositeOver(card),
            containerTheme = container,
            containerThemeHalftone = tint,
            textColorHighlight = tint,
            secondary = tint,
            secondaryVariant = tint,
            secondaryContainer = container.copy(alpha = if (dark) .30f else .20f),
            disabledSliderThumb = primary.copy(alpha = .35f),
            labelOnColor = onPrimary,
            sliderBackground = block,
            background = page,
            backgroundElevated = page,
            backgroundElevatedWithCard = page,
            backgroundWithCard = page,
            surface = card,
            surfaceTop = block,
            surfaceWithCard = card,
            bar = card,
            bottomBar = card,
            card = card,
            cardBackground = card,
            cardPressed = block,
            divider = if (dark) Color(0x1FFFFFFF) else Color(0x14000000),
            outline = if (dark) Color(0x33FFFFFF) else Color(0x1F000000),
            surfaceContainerHighest = inset,
            labelPrimary = label,
            labelPrimaryVariant = label.copy(alpha = base.labelPrimaryVariant.alpha),
            // Enforce WCAG AA semantic contrast floors across Light, Dark, and Pure Black surfaces.
            labelSecondary = label.copy(alpha = base.labelSecondary.alpha.coerceAtLeast(if (dark) 0.72f else 0.70f)),
            labelSecondaryVariant = label.copy(alpha = base.labelSecondaryVariant.alpha.coerceAtLeast(if (dark) 0.70f else 0.68f)),
            labelTertiary = label.copy(alpha = base.labelTertiary.alpha.coerceAtLeast(if (dark) 0.54f else 0.52f)),
            labelQuaternary = label.copy(alpha = base.labelQuaternary.alpha),
        )
    }
}
