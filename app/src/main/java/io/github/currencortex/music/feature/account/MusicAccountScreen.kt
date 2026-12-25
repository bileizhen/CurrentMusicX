package io.github.currencortex.music.feature.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.binding.BindingScreen
import io.github.currencortex.music.feature.binding.BindingViewModel
import io.github.currencortex.music.feature.kugou.KugouAccountScreen
import io.github.currencortex.music.feature.qishui.QishuiAccountScreen
import io.github.currencortex.music.feature.qqmusic.QqAccountScreen
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.MusicSubpage
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.util.viewModelFactory
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/** The route chooses the initial tab. Browsing accounts never changes the playback platform. */
@Composable
internal fun MusicAccountScreen(
    container: AppContainer,
    initial: MusicPlatform,
    onBack: () -> Unit,
    backOverride: MutableState<(() -> Unit)?>,
    onCurrentMusicLogin: () -> Unit,
) {
    var selected by rememberSaveable(initial) { mutableStateOf(initial) }
    val qqCooldown = rememberSaveable { mutableLongStateOf(0L) }
    val kugouCooldown = rememberSaveable { mutableLongStateOf(0L) }
    val biliCooldown = rememberSaveable { mutableLongStateOf(0L) }
    val focus = LocalFocusManager.current
    val page = AccountPage(container, selected, onBack, backOverride) {
        focus.clearFocus()
        selected = it
    }
    // Only the visible platform owns a login form and QR polling job.
    key(selected) {
        when (selected) {
            MusicPlatform.NETEASE -> {
                val vm: BindingViewModel = viewModel(key = initial.accountRoute,
                    factory = viewModelFactory { BindingViewModel(container) })
                BindingScreen(vm, page, onCurrentMusicLogin)
            }
            MusicPlatform.QQ_MUSIC -> QqAccountScreen(container, page, qqCooldown)
            MusicPlatform.KUGOU -> KugouAccountScreen(container, page, kugouCooldown)
            MusicPlatform.QISHUI -> QishuiAccountScreen(container, page)
            MusicPlatform.BILIBILI -> io.github.currencortex.music.feature.bilibili.BilibiliAccountScreen(container, page, biliCooldown)
        }
    }
}

internal class AccountPage(
    private val container: AppContainer,
    private val platform: MusicPlatform,
    private val onBack: () -> Unit,
    private val backOverride: MutableState<(() -> Unit)?>,
    private val onSelect: (MusicPlatform) -> Unit,
) {
    @Composable
    fun Content(
        tag: String,
        busy: Boolean,
        onCancelLogin: (() -> Unit)? = null,
        content: LazyListScope.() -> Unit,
    ) {
        val active = LocalMusicPageActive.current
        val intercept = active && onCancelLogin != null
        val cancel by rememberUpdatedState<() -> Unit> { if (!busy) onCancelLogin?.invoke() }
        // The app dispatches legacy system back outside the page navigation owner.
        DisposableEffect(intercept, backOverride) {
            val handler = { cancel() }
            if (intercept) backOverride.value = handler
            onDispose { if (backOverride.value === handler) backOverride.value = null }
        }
        BackHandler(enabled = intercept) { cancel() }
        val netease = platform == MusicPlatform.NETEASE
        MusicSubpage(
            stringResource(R.string.music_account_title, platform.label), tag, if (intercept) cancel else onBack,
            backTag = if (netease) "binding_back" else "navigate_back",
            actions = {
                if (onCancelLogin != null) MusicTextAction(stringResource(R.string.music_account_cancel), onCancelLogin, enabled = !busy)
            },
        ) { topInset ->
            key(onCancelLogin != null) {
                SpringLazyColumn(
                    Modifier.fillMaxSize().then(if (netease) Modifier.testTag("binding_screen") else Modifier),
                    contentPadding = musicScrollPadding(PaddingValues(16.dp, topInset + 8.dp, 16.dp, 32.dp)),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item("platforms") { AccountTabs(musicAccounts(container), platform, active && !busy, onSelect) }
                    content()
                }
            }
        }
    }
}

@Composable
private fun AccountTabs(
    accounts: List<MusicAccount>,
    selected: MusicPlatform,
    enabled: Boolean,
    onSelect: (MusicPlatform) -> Unit,
) {
    val colors = COUITheme.colorScheme
    SettingsGroup {
        Row(Modifier.fillMaxWidth().selectableGroup().padding(6.dp)) {
            accounts.forEach { account ->
                val platform = account.platform
                val current = platform == selected
                val label = stringResource(account.status.label)
                val name = stringResource(when (platform) {
                    MusicPlatform.NETEASE -> R.string.music_account_netease
                    MusicPlatform.QQ_MUSIC -> R.string.music_account_qq
                    MusicPlatform.KUGOU -> R.string.music_account_kugou
                    MusicPlatform.QISHUI -> R.string.music_account_qishui
                    MusicPlatform.BILIBILI -> R.string.music_account_bilibili
                })
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                        .background(colors.primary.copy(alpha = if (current) .10f else 0f))
                        .testTag("music_account_tab_${platform.name}")
                        .semantics { stateDescription = label }
                        .selectable(current, enabled = enabled, role = Role.Tab) { if (!current) onSelect(platform) }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box {
                        Image(painterResource(platformIcon(platform)), null, Modifier.size(32.dp).clip(CircleShape))
                        if (account.status == AccountStatus.SignedIn || account.status == AccountStatus.Expired) {
                            val expired = account.status == AccountStatus.Expired
                            Icon(if (expired) MusicIcons.Info else MusicIcons.Check, null,
                                Modifier.align(Alignment.BottomEnd).offset(3.dp, 2.dp).size(15.dp)
                                    .background(colors.cardBackground, CircleShape).padding(1.5.dp)
                                    .background(if (expired) colors.error else colors.green, CircleShape).padding(1.dp),
                                tint = colors.labelOnColor)
                        }
                    }
                    Text(name,
                        style = if (current) MusicTheme.typography.actionLink else MusicTheme.typography.bodyCompact,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (current) colors.primary else colors.labelPrimary)
                }
            }
        }
    }
}
