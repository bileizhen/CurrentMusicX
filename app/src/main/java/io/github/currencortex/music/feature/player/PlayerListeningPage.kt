package io.github.currencortex.music.feature.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.data.profile.ProfileUser
import io.github.currencortex.music.data.profile.listeningDuration
import io.github.currencortex.music.feature.account.AccountStatus
import io.github.currencortex.music.feature.account.musicAccounts
import io.github.currencortex.music.feature.profile.UserAvatar
import io.github.currencortex.music.feature.profile.UserRoleBadge
import io.github.currencortex.music.feature.profile.UserTitleBadge
import io.github.currencortex.music.feature.roaming.PersonalRoamingPage
import kotlinx.coroutines.delay
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun PlayerListeningPage(container: AppContainer, onPlay: () -> Unit,
    onBinding: () -> Unit, onDialogActive: (Boolean) -> Unit, onListening: () -> Unit = {}) {
    val account by container.accountRepository.state.collectAsStateWithLifecycle()
    val preferences by container.musicSettings.state.collectAsStateWithLifecycle()
    val platformAccounts = musicAccounts(container)
    val activePlatformAccount = platformAccounts.firstOrNull {
        it.platform == preferences.musicPlatform && it.status == AccountStatus.SignedIn
    } ?: platformAccounts.firstOrNull { it.status == AccountStatus.SignedIn }
    val today by container.todayListening.today.collectAsStateWithLifecycle()
    val user = account.account?.let { ProfileUser(id = it.id, username = it.username, nickname = it.nickname,
        avatar = it.avatar, isAdmin = it.isAdmin, isSuper = it.isSuper, title = it.title) }
        ?: activePlatformAccount?.let { ProfileUser(nickname = it.nickname.ifBlank { it.platform.label }, avatar = it.avatar) }
        ?: ProfileUser(nickname = "未登录")
    LaunchedEffect(container) {
        while (true) { container.todayListening.refresh(); delay(15_000) }
    }
    val colors = COUITheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        PersonalRoamingPage(container,
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(end = maxWidth * .08f).testTag("player_listening_scroll"),
            onPlay, onBinding, onDialogActive) {
            Text("我的聆听", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Card {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        UserAvatar(user, container, size = 48.dp, reserveOverlay = false)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(user.nickname.ifBlank { user.username }, Modifier.testTag("player_side_username"),
                                fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            UserRoleBadge(user.role)
                            UserTitleBadge(user.title)
                        }
                    }
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onListening).testTag("player_open_listening"), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("今日听歌", fontSize = 14.sp)
                            Text("本机播放时长", fontSize = 11.sp, color = colors.labelSecondaryVariant)
                        }
                        Text(listeningDuration(today), Modifier.testTag("player_today_listening"),
                            fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
