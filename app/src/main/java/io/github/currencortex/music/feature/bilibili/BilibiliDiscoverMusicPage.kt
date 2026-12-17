// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.bilibili

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.feature.profile.ProfileDestination
import io.github.currencortex.music.ui.component.LocalMusicBottomInset
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.currencortex.music.ui.component.nativeui.SettingsDivider
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.rootMotionItems

@Composable
fun BilibiliDiscoverMusicPage(container: AppContainer, navigate: (String) -> Unit, onSearch: () -> Unit) {
    val revision by container.biliSession.revision.collectAsStateWithLifecycle()
    val account = container.biliSession.profile
    val bottom = LocalMusicBottomInset.current
    LazyColumn(Modifier.fillMaxSize().testTag("bilibili_discover_music"),
        contentPadding = musicScrollPadding(PaddingValues(start = 16.dp, top = 18.dp, end = 16.dp, bottom = 20.dp + bottom)),
        verticalArrangement = Arrangement.spacedBy(0.dp)) {
        rootMotionItems {
            item(key = "bilibili-actions") {
                SettingsGroup {
                    ProfileDestination("搜索视频", "按标题、UP 主或 BV 号查找", MusicIcons.Search,
                        "bilibili_discover_search") { onSearch() }
                    SettingsDivider(52.dp)
                    ProfileDestination(if (account == null) "连接哔哩哔哩" else account.uname,
                        if (account == null) "登录后可读取账号字幕并播放受限视频" else "已登录 · Lv${account.level}",
                        MusicIcons.Account, "bilibili_discover_account") { navigate("bili/account") }
                }
            }
        }
    }
    @Suppress("UNUSED_VARIABLE") val observedRevision = revision
}
