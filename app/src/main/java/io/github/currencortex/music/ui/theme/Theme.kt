package io.github.currencortex.music.ui.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import io.github.currencortex.music.data.settings.AppearanceSettings
import io.github.currencortex.music.data.settings.ThemeMode
import io.github.currencortex.music.ui.component.nativeui.LocalGlassBlurEnabled
import io.github.currencortex.music.ui.component.nativeui.LocalLiquidGlassEnabled
import io.github.currencortex.music.ui.component.nativeui.ThemeCrossFade
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.Colors
import io.github.suqi8.coui.kmp.theme.DarkStyle

val LocalDarkTheme = staticCompositionLocalOf { false }
@Composable fun isInDarkTheme() = LocalDarkTheme.current

@Composable
fun LeiTheme(
    settings: AppearanceSettings,
    darkSystemBars: Boolean? = null,
    darkStatusBars: Boolean? = null,
    enforceNavigationBarContrast: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val darkBars = darkSystemBars ?: dark
    LaunchedEffect(darkBars, darkStatusBars, enforceNavigationBarContrast) {
        (context as? ComponentActivity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !(darkStatusBars ?: darkBars)
                isAppearanceLightNavigationBars = !darkBars
            }
            if (Build.VERSION.SDK_INT >= 29) {
                window.isNavigationBarContrastEnforced = enforceNavigationBarContrast
            }
        }
    }
    val density = LocalDensity.current
    val resolvedFont = rememberAppearanceFont(settings.customFont)
    val couiStyles = rememberCurrentMusicCouiTextStyles(resolvedFont.fontFamily, resolvedFont.profile, dark)
    val musicTypography = rememberCurrentMusicTypography(resolvedFont.fontFamily, resolvedFont.profile, dark)
    val scaled = remember(density.density, density.fontScale, settings.uiScale, settings.customTextScale, settings.textScale) {
        Density(density.density * settings.uiScale, if (settings.customTextScale) settings.textScale else density.fontScale)
    }
    // Outer COUITheme reads ColorOS's live system dark style so rememberAppearanceColors can
    // lift opaque card tiers in lockstep with the page background, while pureBlack pins Enhanced.
    COUITheme {
        val effectiveDarkStyle = if (settings.pureBlack) DarkStyle.Enhanced else COUITheme.systemDarkStyle
        val colors = rememberAppearanceColors(settings, dark, effectiveDarkStyle)
        CompositionLocalProvider(
            LocalDarkTheme provides dark,
            LocalDensity provides scaled,
            LocalCustomFont provides resolvedFont.fontFamily,
            LocalCustomTypeface provides resolvedFont.typeface,
            LocalAppearanceFontProfile provides resolvedFont.profile,
            LocalMusicTypography provides musicTypography,
            LocalLiquidGlassEnabled provides (settings.liquidGlass && Build.VERSION.SDK_INT >= 33),
            LocalGlassBlurEnabled provides settings.blur,
        ) {
            COUITheme(colors = colors, textStyles = couiStyles, darkStyle = effectiveDarkStyle) {
                ThemeCrossFade(listOf(dark, settings.monet, settings.primaryColor, settings.colorStyle, settings.pureBlack, effectiveDarkStyle)) {
                    content()
                }
            }
        }
    }
}

/**
 * Scoped theme override that replaces [COUITheme.colorScheme] without silently resetting
 * calibrated [COUITheme.textStyles], [LocalMusicTypography], or user custom fonts.
 *
 * When [isDark] differs from the enclosing [LocalDarkTheme] (for example, a forced dark player
 * or media preview sheet inside a light-mode app), typography halation compensation is
 * automatically recalibrated for the nested surface.
 */
@Composable
fun NestedMusicTheme(
    colors: Colors,
    isDark: Boolean = colors.isDark,
    darkStyle: DarkStyle? = COUITheme.darkStyle,
    content: @Composable () -> Unit,
) {
    val parentDark = LocalDarkTheme.current
    val fontFamily = LocalCustomFont.current
    val profile = LocalAppearanceFontProfile.current
    val textStyles = if (isDark == parentDark) {
        COUITheme.textStyles
    } else {
        rememberCurrentMusicCouiTextStyles(fontFamily, profile, isDark)
    }
    val typography = if (isDark == parentDark) {
        LocalMusicTypography.current
    } else {
        rememberCurrentMusicTypography(fontFamily, profile, isDark)
    }
    CompositionLocalProvider(
        LocalDarkTheme provides isDark,
        LocalMusicTypography provides typography,
    ) {
        COUITheme(colors = colors, textStyles = textStyles, darkStyle = darkStyle, content = content)
    }
}
