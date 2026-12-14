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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.ui.component.DecoratedAvatar
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
internal fun BilibiliMeScreen(container: AppContainer, navigate: (String) -> Unit, onSettings: () -> Unit) {
    val revision by container.biliSession.revision.collectAsStateWithLifecycle()
    val account = container.biliSession.profile
    ProfilePageLayout(navigate, onSettings) { topInset ->
        LazyColumn(Modifier.fillMaxSize().testTag("bilibili_profile_screen"),
            contentPadding = musicScrollPadding(PaddingValues(start = 16.dp, top = topInset + 8.dp, end = 16.dp, bottom = 32.dp)),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item("identity") {
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        DecoratedAvatar(account?.face?.takeIf(String::isNotBlank), null, size = 60.dp)
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(account?.uname?.ifBlank { "哔哩哔哩用户" } ?: "未登录", fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold, color = COUITheme.colorScheme.labelPrimary)
                            Text(account?.let { "Lv${it.level} · 哔哩哔哩账号" } ?: "搜索并播放哔哩哔哩视频",
                                fontSize = 13.sp, color = COUITheme.colorScheme.labelSecondaryVariant)
                        }
                    }
                }
            }
            item("services") {
                ProfileCardGroup("音乐服务") {
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
                        ProfileDestination(if (account == null) "登录哔哩哔哩" else "哔哩哔哩账号",
                            if (account == null) "扫码登录以获取需要账号权限的播放地址和字幕" else "管理本机保存的哔哩哔哩登录凭据",
                            io.github.currencortex.music.ui.component.MusicIcons.Account, "open_bilibili_account") {
                            navigate("bili/account")
                        }
                    }
                }
            }
        }
    }
    @Suppress("UNUSED_VARIABLE") val observedRevision = revision
}
