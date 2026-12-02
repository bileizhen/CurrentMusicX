package io.github.currencortex.music.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.BasicComponentDefaults
import io.github.suqi8.coui.kmp.basic.Switch

@Composable
fun SettingsSwitch(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    startAction: (@Composable () -> Unit)? = null,
) {
    if(io.github.currencortex.music.ui.component.nativeui.LocalSettingsComponents.current) {
        io.github.currencortex.music.ui.component.nativeui.SettingsToggle(title,checked,onCheckedChange,modifier,summary,enabled,startAction)
        return
    }
    BasicComponent(
        modifier = modifier.semantics { toggleableState = if (checked) ToggleableState.On else ToggleableState.Off },
        title = title,
        insideMargin = when {
            !LocalMusicDialogContent.current -> BasicComponentDefaults.InsideMargin
            LocalMusicDialogEdgeToEdge.current -> PaddingValues(horizontal = 24.dp, vertical = 12.dp)
            else -> PaddingValues(vertical = 8.dp)
        },
        startAction = startAction,
        summary = summary,
        enabled = enabled,
        role = Role.Switch,
        onClick = { onCheckedChange(!checked) },
        endActions = { Switch(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange) },
    )
}
