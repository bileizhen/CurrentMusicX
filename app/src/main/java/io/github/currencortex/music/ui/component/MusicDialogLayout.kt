package io.github.currencortex.music.ui.component

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonColors
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.ButtonMaterial
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButtonColors
import io.github.suqi8.coui.kmp.layout.DialogButtonBarDefaults
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Dialog-only spacing; page rows keep their existing insets. */
internal val LocalMusicDialogContent = staticCompositionLocalOf { false }
private val LocalDialogActionRow = staticCompositionLocalOf { false }

@Composable
fun MusicDialogActions(modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(10.dp),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit) {
    CompositionLocalProvider(LocalDialogActionRow provides true) {
        Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement, verticalAlignment, content)
    }
}

/** Unified COUI 17 capsule button for dialog footers and standalone dialog actions. */
@Composable
fun MusicDialogButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, cornerRadius: androidx.compose.ui.unit.Dp = ButtonDefaults.CornerRadius,
    minWidth: androidx.compose.ui.unit.Dp = 0.dp,
    minHeight: androidx.compose.ui.unit.Dp = 44.dp,
    colors: TextButtonColors = musicDialogButtonColors(),
    insideMargin: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    textStyle: TextStyle? = null, fillWidth: Boolean = true, destructive: Boolean = false) {
    val scheme = COUITheme.colorScheme
    val buttonColors = if (destructive) {
        ButtonDefaults.buttonColors(color = scheme.error, contentColor = scheme.onError)
    } else {
        remember(colors) {
            ButtonColors(
                color = colors.color,
                disabledColor = colors.disabledColor,
                contentColor = colors.textColor,
                disabledContentColor = colors.disabledTextColor,
            )
        }
    }
    Button(
        onClick = onClick,
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .then(if (LocalDialogActionRow.current) Modifier.fillMaxHeight() else Modifier)
            .heightIn(min = minHeight)
            .widthIn(min = minWidth),
        enabled = enabled,
        cornerRadius = cornerRadius,
        minWidth = minWidth,
        minHeight = minHeight,
        colors = buttonColors,
        insideMargin = insideMargin,
        material = ButtonMaterial.None,
    ) {
        Text(
            text = text,
            textAlign = TextAlign.Center,
            style = textStyle ?: MusicTheme.typography.buttonPrimary,
        )
    }
}

@Composable private fun musicDialogButtonColors(): TextButtonColors = DialogButtonBarDefaults.buttonColors()
