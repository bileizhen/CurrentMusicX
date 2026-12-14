package io.github.currencortex.music.feature.profile

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.*
import io.github.currencortex.music.ui.component.DecoratedAvatar
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.SpringLazyColumn
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.currencortex.music.ui.component.nativeui.MusicSubpage
import io.github.currencortex.music.ui.component.nativeui.SettingsListSection
import io.github.currencortex.music.ui.component.platformIcon
import io.github.currencortex.music.ui.component.rememberPageNavigationSource
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
fun AccountHubScreen(container: AppContainer, navigate: (String) -> Unit, onBack: () -> Unit) {
    val account by container.accountRepository.state.collectAsStateWithLifecycle()
    val services = musicAccounts(container)
    LaunchedEffect(account.account?.id) {
        if (services.any { it.status == AccountStatus.Unknown }) appResult { container.bindingRepository.cachedStatus() }
    }
    val native = account.account == null && container.nativeNetease != null
    // A failed startup refresh leaves the cached account's role intact and the admin page
    // reports its own errors, so being offline must not hide the entry.
    val administrator = !account.loading &&
        account.account?.let { it.isAdmin || it.isSuper || it.isOwner } == true
    MusicSubpage("账号", "account_page", onBack) { topInset ->
        SpringLazyColumn(Modifier.fillMaxSize().testTag("account_page"),
            contentPadding = musicScrollPadding(PaddingValues(16.dp, topInset + 8.dp, 16.dp, 32.dp)),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item("services") {
                SettingsListSection("音乐服务") {
                    CardListGroup {
                        services.forEach { service ->
                            item { ServiceRow(service) { navigate(service.platform.accountRoute) } }
                        }
                    }
                }
            }
            item("account") {
                SettingsListSection("账号") {
                    CardListGroup {
                        if (native) item {
                            ProfileDestination(stringResource(R.string.music_account_project_login),
                                stringResource(R.string.music_account_project_summary), MusicIcons.Account,
                                "account_project_login") { navigate("user/login") }
                        } else item {
                            ProfileDestination("账号与安全", "切换账号、修改密码与退出登录", MusicIcons.Account,
                                "account_security") { navigate("user/security") }
                        }
                        if (administrator) item {
                            ProfileDestination("管理员面板", "用户、公告、设备与系统管理", MusicIcons.Storage,
                                "account_admin") { navigate("user/admin") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ServiceRow(service: MusicAccount, fromProfile: Boolean = false, onClick: () -> Unit) {
    val title = service.platform.label
    val identified = service.status == AccountStatus.SignedIn || service.status == AccountStatus.Expired
    val summary = listOfNotNull(stringResource(service.status.label),
        service.nickname.takeIf { identified && it.isNotBlank() && it != title }).joinToString(" · ")
    val source = rememberPageNavigationSource(title, summary)
    val tag = if (fromProfile) when (service.platform) {
        MusicPlatform.NETEASE -> "open_binding"
        MusicPlatform.QQ_MUSIC -> "open_qq_binding"
        MusicPlatform.KUGOU -> "open_kugou_binding"
        MusicPlatform.QISHUI -> "open_qishui_binding"
        MusicPlatform.BILIBILI -> "open_bilibili_account"
    } else when (service.platform) {
        MusicPlatform.NETEASE -> "account_binding"
        MusicPlatform.QQ_MUSIC -> "account_qq"
        MusicPlatform.KUGOU -> "account_kugou"
        MusicPlatform.QISHUI -> "account_qishui"
        MusicPlatform.BILIBILI -> "account_bilibili"
    }
    BasicComponent(
        title = title, summary = summary,
        modifier = Modifier.testTag(tag).then(source.modifier),
        startAction = { Image(painterResource(platformIcon(service.platform)), null, Modifier.size(32.dp).clip(CircleShape)) },
        endActions = {
            if (identified && service.avatar.isNotBlank()) DecoratedAvatar(service.avatar, null, size = 32.dp)
            Icon(MusicIcons.Forward, null, Modifier.size(16.dp), tint = COUITheme.colorScheme.labelTertiary)
        },
        onClick = { source.open(onClick) },
    )
}
