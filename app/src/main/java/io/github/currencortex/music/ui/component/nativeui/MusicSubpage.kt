package io.github.currencortex.music.ui.component.nativeui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.LocalMusicBottomInset
import io.github.suqi8.coui.kmp.basic.TopAppBarDefaults
import io.github.suqi8.coui.kmp.theme.LocalContentColor
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Shared COUI 17 page chrome for account forms, grids and music lists with their own scroll state. */
@Composable internal fun MusicSubpage(title: String, tag: String, onBack: (() -> Unit)? = null,
    backTag: String = "navigate_back", toolbarTag: String = "${tag}_toolbar", modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}, toolbar: (@Composable () -> Unit)? = null,
    content: @Composable (Dp) -> Unit) {
    val bottomNavInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val windowLayout = io.github.currencortex.music.ui.component.LocalMusicWindowLayout.current
    SettingsUiScope(couiPage = true) {
        CompositionLocalProvider(
            LocalContentColor provides COUITheme.colorScheme.labelPrimary,
            LocalMusicBottomInset provides (LocalMusicBottomInset.current + bottomNavInset),
        ) {
            Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))) {
                SettingsScrollLayout(
                    Modifier.widthIn(max = windowLayout.contentMaxWidth).fillMaxSize().align(androidx.compose.ui.Alignment.TopCenter)
                        .testTag(tag),
                    toolbarHeight = if (toolbar == null) TopAppBarDefaults.CollapsedHeight else SettingsToolbarHeight,
                    topBar = {
                        if (toolbar != null) Box(Modifier.statusBarsPadding()) { toolbar() }
                        else SettingsTopBar(title, onBack, tag = toolbarTag, backTag = backTag, actions = actions)
                    },
                    content = content,
                )
            }
        }
    }
}
