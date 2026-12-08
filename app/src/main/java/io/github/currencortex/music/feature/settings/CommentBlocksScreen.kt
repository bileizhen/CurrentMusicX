package io.github.currencortex.music.feature.settings

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.profile.CommentBlockedUser
import io.github.currencortex.music.ui.component.nativeui.*
import kotlinx.coroutines.launch

@Composable internal fun CommentBlocksScreen(container: AppContainer) {
    val account by container.accountRepository.state.collectAsStateWithLifecycle()
    val settings by container.musicSettings.state.collectAsStateWithLifecycle()
    val blocks = container.commentBlocks
    val revision by blocks.revision.collectAsStateWithLifecycle()
    val owner = remember(account, settings.server) { blocks.owner() }
    val users = remember(owner, revision) { blocks.cached(owner) }
    val scope = rememberCoroutineScope()
    var busy by remember(owner) { mutableStateOf(false) }
    var error by remember(owner) { mutableStateOf<String?>(null) }
    var removing by remember(owner) { mutableStateOf<CommentBlockedUser?>(null) }
    suspend fun refresh() {
        if (owner == null) return
        busy = true
        val result = appResult { blocks.refresh(owner) }
        error = (result as? AppResult.Failure)?.message
        busy = false
    }
    LaunchedEffect(owner) { refresh() }
    SettingsPage("评论黑名单", "comment_blocks") {
        item {
            SettingsHint("隐藏已拉黑用户的帖子评论与回复。黑名单按服务器和账号同步。")
            if (owner == null) SettingsHint("登录 CurrentMusic 账号后管理评论黑名单。")
            error?.let { SettingsHint(it, error = true) }
            if (owner != null) SettingsActionButton(if (busy) "同步中…" else "刷新", { scope.launch { refresh() } }, enabled = !busy)
        }
        if (owner != null && users.isEmpty() && !busy && error == null) item { SettingsHint("黑名单为空") }
        users.forEach { user ->
            item(user.id) {
                SettingsGroup {
                    SettingsPreference(user.nickname.ifBlank { "用户 ${user.id}" }, "移出黑名单", onClick = { if (!busy) removing = user })
                }
            }
        }
    }
    removing?.let { user ->
        SettingsDialog(true, "移出黑名单？", { if (!busy) removing = null },
            summary = "恢复显示 ${user.nickname.ifBlank { "用户 ${user.id}" }} 的评论与回复。",
            positiveText = "移除", positiveEnabled = !busy, negativeText = "取消", negativeEnabled = !busy,
            onPositive = {
                if (owner != null) {
                    busy = true
                    scope.launch {
                        val result = appResult { blocks.set(owner, user, false) }
                        error = (result as? AppResult.Failure)?.message
                        busy = false
                        if (result is AppResult.Success) removing = null
                    }
                }
            }) { error?.let { SettingsHint(it, error = true) } }
    }
}
