package io.github.currencortex.music.feature.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.KugouEngineLibraries
import io.github.currencortex.music.core.update.UpdateSource
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.currencortex.music.ui.component.nativeui.SettingsDivider
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsHint
import io.github.currencortex.music.ui.component.nativeui.SettingsNativePage
import io.github.currencortex.music.ui.component.nativeui.SettingsPreference
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.suqi8.coui.kmp.basic.LinearProgressIndicator

@Composable
internal fun KugouEffectsPackageScreen(vm: SoundEffectsViewModel, onBack: () -> Unit) {
    val engineReady by vm.kugouEffectsReady.collectAsStateWithLifecycle()
    val transfer by vm.kugouImport.collectAsStateWithLifecycle()
    val settings by vm.updateSettings.collectAsStateWithLifecycle()
    val supported = "arm64-v8a" in Build.SUPPORTED_ABIS
    val downloadSize = MusicTextFormat.valueWithUnit(
        String.format(
            LocalLocale.current.platformLocale,
            "%.1f",
            KugouEngineLibraries.DOWNLOAD_SIZE / 1_000_000.0,
        ),
        "MB",
    )
    val source = settings.effectiveDownloadSource
    var showImport by rememberSaveable { mutableStateOf(false) }
    var confirmRemoval by rememberSaveable { mutableStateOf(false) }
    val selectApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::importKugou)
    }

    SettingsNativePage(
        title = "酷狗音效",
        tag = "kugou_effects_package",
        onBack = onBack,
        padding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp),
        verticalSpacing = 16.dp,
    ) {
        item {
            SettingsGroup {
                SettingsPreference(
                    "酷狗音效包",
                    when {
                        transfer.removing -> "正在移除"
                        engineReady -> "已安装"
                        !supported -> "仅支持 ARM64 设备"
                        else -> "3D 丽音 Plus、黑钻蝰蛇、Livehouse、HiFi 现场及 DTS 等酷狗官方音效"
                    },
                )
                if (supported || transfer.loading || transfer.message != null) {
                    Column(
                        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (transfer.loading) {
                            val progress = transfer.progress
                            if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else LinearProgressIndicator(
                                progress = progress / 100f,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SettingsHint(
                                transfer.message.orEmpty() + (progress?.let { " $it%" } ?: ""),
                                Modifier.testTag("kugou_engine_import_status"),
                            )
                        } else if (!engineReady && supported) {
                            GlassActionButton(
                                if (transfer.failed) "重试下载 · $downloadSize" else "下载 · $downloadSize",
                                vm::downloadKugouEffects,
                                Modifier.testTag("kugou_download_engine"),
                                primary = true,
                            )
                        }
                        if (!transfer.loading) {
                            transfer.message?.let { SettingsHint(it, error = transfer.failed) }
                        }
                    }
                }
            }
        }
        if (!engineReady && supported) {
            item {
                SettingsGroup {
                    SettingsPreference(
                        "下载源",
                        if (source == UpdateSource.CURRENTMUSIC) {
                            "跟随「检查更新」 · 专用镜像不提供音效包，优先尝试 GitHub"
                        } else {
                            "跟随「检查更新」 · ${source.label}"
                        },
                    )
                }
            }
        }
        if (!engineReady && supported) {
            item {
                SettingsGroup {
                    SettingsPreference(
                        "其他安装方式",
                        "导入兼容的酷狗音效引擎",
                        enabled = !transfer.loading,
                        onClick = { showImport = !showImport },
                    )
                    if (showImport) {
                        SettingsDivider()
                        SettingsPreference(
                            "从已安装的酷狗音乐导入",
                            enabled = !transfer.loading,
                            onClick = vm::importInstalledKugou,
                        )
                        SettingsDivider()
                        SettingsPreference(
                            "选择酷狗安装包",
                            enabled = !transfer.loading,
                            onClick = {
                                selectApk.launch(
                                    arrayOf(
                                        "application/vnd.android.package-archive",
                                        "application/octet-stream",
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }
        if (engineReady && !transfer.loading) {
            item {
                SettingsGroup {
                    if (confirmRemoval) {
                        SettingsPreference("移除酷狗音效包？", "删除已下载的酷狗音效引擎，并关闭酷狗音效。")
                        Row(
                            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassActionButton("取消", { confirmRemoval = false }, Modifier.weight(1f))
                            GlassActionButton(
                                "确认移除",
                                {
                                    confirmRemoval = false
                                    showImport = false
                                    vm.removeKugouEffects()
                                },
                                Modifier.weight(1f).testTag("confirm_remove_kugou_effects"),
                                destructive = true,
                            )
                        }
                    } else {
                        SettingsPreference(
                            "移除音效包",
                            modifier = Modifier.testTag("remove_kugou_effects"),
                            onClick = { confirmRemoval = true },
                        )
                    }
                }
            }
        }
    }
}
