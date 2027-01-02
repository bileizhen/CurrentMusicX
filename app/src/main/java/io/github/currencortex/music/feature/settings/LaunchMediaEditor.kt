package io.github.currencortex.music.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.settings.*
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.LocalDarkTheme
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal class LaunchEditor {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var expanded by mutableStateOf(false)
    lateinit var pick: () -> Unit
    lateinit var clear: () -> Unit
}

// Keep the activity result registered even when LazyColumn recycles the opening row.
@Composable internal fun rememberLaunchEditor(vm: SettingsViewModel): LaunchEditor {
    val editor = remember(vm) { LaunchEditor() }
    val scope = rememberCoroutineScope()
    fun replace(uri: Uri?) {
        if (editor.busy) return
        editor.busy = true
        editor.error = null
        scope.launch {
            try {
                requireNotNull(vm.launchMedia).replace(uri)
                editor.expanded = uri != null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                editor.error = "操作失败，请检查存储空间，选择 200 MB 以内的图片或至少 0.5 秒的视频"
            } finally {
                editor.busy = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) replace(uri)
    }
    editor.pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
    editor.clear = { replace(null) }
    return editor
}

@Composable internal fun LaunchMediaPreference(config: AppearanceSettings, vm: SettingsViewModel, editor: LaunchEditor) {
    val saved = config.launchMedia
    val file = remember(saved.name) { vm.launchMedia?.file(saved) }
    SettingsPreference("开屏背景", when {
        editor.busy -> "正在保存到本机…"
        editor.error != null -> editor.error
        file == null -> "本地图片或视频"
        config.launchStyle == LaunchStyle.NONE -> "已关闭开屏动画，选择上方样式后生效"
        editor.expanded -> "调整后自动保存"
        else -> (if (saved.video) "视频" else "图片") + " · " + saved.effect.label
    }, Modifier.testTag("launch_media_edit"), enabled = !editor.busy, onClick = {
        editor.expanded = !editor.expanded
    }, trailing = {
        Text(if (editor.expanded) "收起" else "展开", style = MusicTheme.typography.actionLink,
            color = COUITheme.colorScheme.primary)
    })
    if (!editor.expanded) return
    if (file == null) {
        SettingsPreference("选择图片或视频", "仅保存在本机，最大 200 MB", enabled = !editor.busy, onClick = editor.pick)
        return
    }
    var draft by remember(saved.name) { mutableStateOf(saved) }
    fun save(next: LaunchMedia) {
        draft = next.normalized()
        vm.updateLaunchMedia(draft)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        key(file) {
            LaunchCropPreview(draft, file,
                light = !draft.standalone && config.launchStyle == LaunchStyle.CLASSIC && !LocalDarkTheme.current,
                enabled = !editor.busy, change = { draft = it }, save = ::save)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = editor.pick, enabled = !editor.busy, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColorsPrimary(), material = ButtonMaterial.None) {
                Text("更换素材", style = COUITheme.textStyles.buttonM)
            }
            Button(onClick = editor.clear, enabled = !editor.busy, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(), material = ButtonMaterial.None) {
                Text("恢复默认", style = COUITheme.textStyles.buttonM)
            }
        }
        SettingsSegmentedControl(listOf("叠加开屏动画", "仅显示背景"), if (draft.standalone) 1 else 0,
            { save(draft.copy(standalone = it == 1)) }, tag = "launch_media_mode")
        SettingsSegmentedControl(LaunchEffect.entries.map { it.label }, draft.effect.ordinal,
            { save(draft.copy(effect = LaunchEffect.entries[it])) }, tag = "launch_media_effect")
        if (!draft.video && (draft.standalone || draft.effect in listOf(LaunchEffect.PUSH, LaunchEffect.PULL))) {
            MediaSlider(if (draft.standalone) "展示时长" else "动效时长",
                seconds(draft.length), draft.length.toFloat(), 500f..draft.maxLength.toFloat(),
                { draft = draft.copy(length = it.roundToLong()) }, { save(draft) })
        }
        MediaSlider("遮罩强度", percent(draft.shade), draft.shade, 0f..0.9f,
            { draft = draft.copy(shade = it) }, { save(draft) })
        Text(if (draft.standalone) "按所选时长显示，双击可跳过" else "跟随上方动画结束，双击可跳过",
            style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
        Button(onClick = { editor.expanded = false }, modifier = Modifier.fillMaxWidth().testTag("launch_media_done"),
            enabled = !editor.busy, colors = ButtonDefaults.buttonColors(), material = ButtonMaterial.None) {
            Text("完成并收起", style = COUITheme.textStyles.buttonM)
        }
    }
}

private fun seconds(ms: Long) = "%.2f 秒".format(ms / 1000.0)
private fun percent(value: Float) = (value * 100).roundToInt().toString() + "%"

@Composable private fun MediaSlider(title: String, label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    change: (Float) -> Unit, finish: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MusicTheme.typography.preferenceTitle, color = COUITheme.colorScheme.labelPrimary)
        Text(label, style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
    }
    Slider(value = value, onValueChange = change, onValueChangeFinished = finish, valueRange = range,
        modifier = Modifier.fillMaxWidth().testTag("launch_media_" + title))
}
