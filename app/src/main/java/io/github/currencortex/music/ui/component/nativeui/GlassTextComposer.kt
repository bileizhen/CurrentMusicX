package io.github.currencortex.music.ui.component.nativeui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Stable editable surface; only the action slots deform, so dragging text keeps the caret aligned. */
@Composable internal fun GlassTextComposer(value: String, onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier, fieldModifier: Modifier = Modifier,
    placeholder: String = "输入消息…", enabled: Boolean = true,
    leading: @Composable () -> Unit, trailing: @Composable () -> Unit) {
    val colors = COUITheme.colorScheme
    val inputStyle = MusicTheme.typography.bodyPrimary
    Row(modifier.fillMaxWidth().glassSurface(LocalGlassBackdrop.current, RoundedCornerShape(28.dp))
        .padding(6.dp), verticalAlignment = Alignment.Bottom) {
        leading()
        BasicTextField(value, onValueChange, fieldModifier.weight(1f).heightIn(min = 44.dp)
            .padding(horizontal = 8.dp, vertical = 11.dp), enabled = enabled,
            textStyle = inputStyle.copy(color = colors.labelPrimary),
            cursorBrush = SolidColor(colors.primary), maxLines = 5,
            decorationBox = { field -> Box {
                if (value.isEmpty()) Text(placeholder, Modifier.clearAndSetSemantics {},
                    style = inputStyle, color = colors.labelTertiary)
                field()
            } })
        trailing()
    }
}
