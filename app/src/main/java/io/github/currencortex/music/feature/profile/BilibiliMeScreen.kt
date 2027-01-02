// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.feature.bilibili.biliAccountIdentifier
import io.github.currencortex.music.feature.bilibili.biliVipLabel
import io.github.currencortex.music.ui.component.DecoratedAvatar
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
internal fun BilibiliMeScreen(container: AppContainer, navigate: (String) -> Unit, onSettings: () -> Unit) {
    val revision by container.biliSession.profileRevision.collectAsStateWithLifecycle()
    val account = remember(container, revision) { container.biliSession.profile }
    val expired = remember(container, revision) { container.biliSession.expired }
    val defaultVip = stringResource(R.string.music_account_bili_vip_default)
    val annualVip = stringResource(R.string.music_account_bili_vip_annual)
    ProfilePageLayout(navigate, onSettings) { topInset ->
        LazyColumn(Modifier.fillMaxSize().testTag("bilibili_profile_screen"),
            contentPadding = musicScrollPadding(PaddingValues(start = 16.dp, top = topInset + 8.dp, end = 16.dp, bottom = 32.dp)),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item("identity") {
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        DecoratedAvatar(account?.face?.takeIf(String::isNotBlank), null, size = 60.dp)
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                            val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
                            Text(account?.uname?.ifBlank { "哔哩哔哩用户" } ?: "未登录", style = MusicTheme.typography.sectionTitle,
                                color = COUITheme.colorScheme.labelPrimary)
                            val subtitle = account?.let { profile ->
                                MusicTextFormat.joinMetadata(
                                    biliAccountIdentifier(profile).takeIf(String::isNotBlank),
                                    if (expired) "需重新登录" else biliVipLabel(profile, defaultVip, annualVip),
                                ).ifBlank { "哔哩哔哩账号" }
                            } ?: "搜索并播放哔哩哔哩视频"
                            Text(subtitle, style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = tabularFeatures),
                                color = if (expired) COUITheme.colorScheme.error else COUITheme.colorScheme.labelSecondaryVariant)
                        }
                    }
                }
            }
            item("services") {
                ProfileCardGroup("音乐服务") {
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
                        CachedPlaylistDestination(navigate)
                        FollowedArtistsDestination(navigate)
                        ProfileDestination(if (account == null) "登录哔哩哔哩" else "哔哩哔哩账号",
                            if (account == null) "支持扫码、手机验证码与密码登录，解锁高音质、收藏夹与字幕"
                            else if (expired) "登录已失效，请重新登录"
                            else "查看大会员权益、账号信息与管理本机登录凭据",
                            io.github.currencortex.music.ui.component.MusicIcons.Account, "open_bilibili_account") {
                            navigate("bili/account")
                        }
                    }
                }
            }
        }
    }
}
