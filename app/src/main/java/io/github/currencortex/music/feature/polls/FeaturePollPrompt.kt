package io.github.currencortex.music.feature.polls

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.BuildConfig
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.polls.FeaturePoll
import io.github.currencortex.music.core.polls.FeaturePollApi
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.util.showMusicMessage
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun FeaturePollPrompt(container: AppContainer, accountId: Long?, revision: Long, eligible: Boolean) {
    if (accountId == null) return
    key(accountId, revision) {
        val context = LocalContext.current
        val session = remember { container.projectSession() }
        if (session.token.isNullOrBlank()) return@key
        val prefs = remember { context.getSharedPreferences("ci_feature_polls", Context.MODE_PRIVATE) }
        fun skippedKey(id: Long) = "${session.server}:$accountId:$id"
        fun current() = revision == container.accountRepository.sessionRevision.value &&
            session == container.projectSession() && accountId == container.accountRepository.state.value.account?.id
        // After recreation, recheck an interrupted request or an unanswered poll.
        var finished by rememberSaveable { mutableStateOf(false) }
        var poll by remember { mutableStateOf<FeaturePoll?>(null) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val ready = eligible && lifecycle == Lifecycle.State.RESUMED
        LaunchedEffect(ready) {
            if (!ready || finished || poll != null) return@LaunchedEffect
            delay(5000)
            if (!current()) return@LaunchedEffect
            try {
                val items = FeaturePollApi.list(container.apiClient, session, BuildConfig.VERSION_NAME)
                if (current()) {
                    poll = items.firstOrNull { !prefs.getBoolean(skippedKey(it.id), false) }
                    finished = poll == null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                finished = true // Avoid retrying a failed startup check on each navigation.
            }
        }
        val item = poll ?: return@key
        if (!ready) return@key
        fun finish() {
            finished = true
            poll = null
        }
        fun skip() {
            if (!busy) prefs.edit().putBoolean(skippedKey(item.id), true).apply()
            finish()
        }
        fun vote(like: Boolean) {
            if (busy || !current()) return
            busy = true
            error = null
            scope.launch {
                try {
                    FeaturePollApi.vote(container.apiClient, session, BuildConfig.VERSION_NAME, item.id, like)
                    finish()
                    if (current()) context.showMusicMessage("已投票，感谢反馈")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!current()) return@launch
                    when ((e as? ApiException)?.status) {
                        404, 409 -> {
                            finish()
                            context.showMusicMessage("该投票已结束或不可用")
                        }
                        401 -> error = "登录已失效，请重新登录"
                        429 -> error = "操作频繁，请稍后再试"
                        else -> error = "投票未成功，请重试"
                    }
                } finally {
                    busy = false
                }
            }
        }
        MusicDialog(title = "CI 新功能投票", onDismiss = ::skip, footer = {
            MusicDialogActions {
                MusicDialogButton("点踩", { vote(false) }, Modifier.weight(1f), enabled = !busy)
                MusicDialogButton("点赞", { vote(true) }, Modifier.weight(1f), enabled = !busy)
            }
            MusicDialogButton(if (busy) "正在提交，关闭窗口" else "跳过本次投票", ::skip)
        }) {
            val colors = COUITheme.colorScheme
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.title, style = MusicTheme.typography.sectionTitle, color = colors.labelPrimary)
                listOf(item.summary, item.detail).filter(String::isNotBlank).distinct().forEach {
                    Text(it, style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
                }
                error?.let { Text(it, color = colors.error) }
            }
        }
    }
}
