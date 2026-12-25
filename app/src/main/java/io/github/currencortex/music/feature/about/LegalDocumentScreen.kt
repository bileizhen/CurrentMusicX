package io.github.currencortex.music.feature.about


import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.config.AppMetadata
import io.github.currencortex.music.ui.component.SpringLazyColumn
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.currencortex.music.ui.component.nativeui.SettingsDivider
import io.github.currencortex.music.ui.component.nativeui.SettingsSection
import io.github.currencortex.music.ui.component.nativeui.SettingsTopBar
import io.github.currencortex.music.ui.component.nativeui.SettingsUiScope
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class LegalDocument(val title: String, val asset: String) {
    LICENSE("开源许可", "legal/GPL-3.0.txt"),
    NOTICES("第三方声明", "legal/NOTICES.md"),
    APACHE("Apache License 2.0", "legal/APACHE-2.0.txt"),
    AGPL("GNU AGPL 3.0", "legal/AGPL-3.0.txt"),
    LGPL("GNU LGPL 3.0", "legal/LGPL-3.0.txt"),
    PRIVACY("隐私说明", "legal/PRIVACY.md"),
}

@Composable
fun LegalDocumentScreen(document: LegalDocument, onBack: () -> Unit, onOpenDocument: (LegalDocument) -> Unit) {
    SettingsUiScope {
    val context = LocalContext.current
    var text by remember(document) { mutableStateOf<String?>(null) }
    var error by remember(document) { mutableStateOf<String?>(null) }
    var attempt by remember(document) { mutableStateOf(0) }
    LaunchedEffect(document, attempt) {
        error = null
        try {
            text = withContext(Dispatchers.IO) {
                context.assets.open(document.asset).bufferedReader().use { it.readText() }
                    .replace("\r\n", "\n").replace('\r', '\n')
                    .replace("@@APP_NAME@@", AppMetadata.APP_NAME)
                    .replace("@@ISSUES_URL@@", AppMetadata.ISSUES_URL)
            }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { error = "文档暂时无法读取，请重试。" }
    }
    val paragraphs = remember(text) { text?.split(Regex("\\n\\s*\\n")) ?: emptyList() }
    io.github.currencortex.music.ui.component.nativeui.SettingsScrollLayout(Modifier.fillMaxSize(),topBar = {
        SettingsTopBar(document.title,onBack)
    }) { topInset ->
    SpringLazyColumn(Modifier.fillMaxSize().testTag("legal_document"), contentPadding = musicScrollPadding(PaddingValues(16.dp, topInset+24.dp, 16.dp, 48.dp))) {
        if (document == LegalDocument.LICENSE) item {
            SettingsSection("组件许可") {
            io.github.currencortex.music.ui.component.PageNavigationPreference(title = "Apache License 2.0",
                summary = "COUI、AndroidX 等组件的许可", onClick = { onOpenDocument(LegalDocument.APACHE) })
            io.github.currencortex.music.ui.component.PageNavigationPreference(title = "GNU LGPL 3.0",
                summary = "歌曲标签组件 Jaudiotagger 的许可", onClick = { onOpenDocument(LegalDocument.LGPL) })
            SettingsDivider()
            io.github.currencortex.music.ui.component.PageNavigationPreference(title = "GNU AGPL 3.0",
                summary = "Folia 莫奈歌词动画移植组件的许可", onClick = { onOpenDocument(LegalDocument.AGPL) })
            }
        }
        if (error != null) item { BasicComponent(title = error, summary = "点击重试", onClick = { attempt++ }) }
        else if (text == null) item { Text("正在读取…", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant) }
        val isMonoLicense = document.asset.endsWith(".txt")
        itemsIndexed(paragraphs) { index, paragraph ->
            val heading = paragraph.startsWith('#')
            SelectionContainer {
                Text(
                    text = if (heading) paragraph.trimStart('#', ' ') else paragraph,
                    modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).padding(
                        top = if (heading) {
                            if (index == 0) 8.dp else MusicTypographySpacing.SectionGapAbove
                        } else 0.dp,
                        bottom = if (heading) MusicTypographySpacing.SectionGapBelow else if (isMonoLicense) 10.dp else 12.dp,
                    ),
                    style = when {
                        heading -> MusicTheme.typography.sectionTitle
                        isMonoLicense -> MusicTheme.typography.codeInline.copy(lineBreak = LineBreak.Paragraph)
                        else -> MusicTheme.typography.bodyReading
                    },
                )
            }
        }
    }
}

    }
}
