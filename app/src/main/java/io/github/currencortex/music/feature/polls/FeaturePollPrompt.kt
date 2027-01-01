package io.github.currencortex.music.feature.polls

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.BuildConfig
import io.github.currencortex.music.core.polls.FeaturePoll
import io.github.currencortex.music.core.polls.FeaturePollApi
import io.github.currencortex.music.core.polls.PollFailure
import io.github.currencortex.music.core.polls.afterVote
import io.github.currencortex.music.core.polls.pollFailure
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun FeaturePollPrompt(container: AppContainer, accountId: Long?, revision: Long, eligible: Boolean) {
    if (accountId == null) return
    key(accountId, revision) { PollSession(container, accountId, revision, eligible) }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PollSession(container: AppContainer, accountId: Long, revision: Long, eligible: Boolean) {
    val context = LocalContext.current
    val session = remember { container.projectSession() }
    if (session.token.isNullOrBlank()) return
    val prefs = remember { context.getSharedPreferences("ci_feature_polls", Context.MODE_PRIVATE) }
    fun skippedKey(id: Long) = "${session.server}:$accountId:$id"
    fun current() = revision == container.accountRepository.sessionRevision.value &&
        session == container.projectSession() && accountId == container.accountRepository.state.value.account?.id
    // After recreation, recheck an interrupted request or an unanswered poll.
    var finished by rememberSaveable { mutableStateOf(false) }
    var poll by remember { mutableStateOf<FeaturePoll?>(null) }
    var pending by remember { mutableStateOf<Boolean?>(null) }
    var editing by remember { mutableStateOf(false) }
    var estimated by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<PollFailure?>(null) }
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
                poll = items.sortedBy { it.myVote != null }.firstOrNull { !prefs.getBoolean(skippedKey(it.id), false) }
                finished = poll == null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            finished = true // Avoid retrying a failed startup check on each navigation.
        }
    }
    val item = poll ?: return
    if (!ready) return
    val busy = pending != null
    val terminal = error?.terminal == true
    val result = item.myVote != null && !editing
    fun close() {
        if (pending != null) return
        if (item.myVote != null || terminal) {
            prefs.edit().putBoolean(skippedKey(item.id), true).apply()
        }
        finished = true
        poll = null
    }
    fun vote(like: Boolean) {
        if (pending != null || terminal || !current()) return
        pending = like
        error = null
        scope.launch {
            try {
                val counts = FeaturePollApi.vote(container.apiClient, session, BuildConfig.VERSION_NAME, item.id, like)
                if (!current()) return@launch
                estimated = counts == null
                poll = item.afterVote(like, counts)
                editing = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current()) error = pollFailure(e)
            } finally {
                pending = null
            }
        }
    }
    MusicDialog(title = null, onDismiss = ::close, alignContent = false, footer = {
        when {
            terminal -> MusicDialogButton("关闭", ::close)
            result -> {
                MusicDialogButton("完成", ::close)
                QuietAction("修改选择") { editing = true }
            }
            else -> {
                error?.let { Text(it.message, color = COUITheme.colorScheme.error) }
                MusicDialogActions {
                    listOf(true, false).forEach { like ->
                        val colors = COUITheme.colorScheme
                        val tint = if (like) colors.primary else colors.error
                        val selected = item.myVote == if (like) "like" else "dislike"
                        val label = when {
                            pending == like -> "提交中…"
                            like -> "👍 支持"
                            else -> "👎 暂不需要"
                        }
                        Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(tint.copy(alpha = if (like) .17f else .08f))
                            .clickable(enabled = !busy && !selected, role = Role.Button) { vote(like) }
                            .padding(6.dp), contentAlignment = Alignment.Center) {
                            Text(if (selected) "已选 · $label" else label,
                                color = if (busy && pending != like || selected) colors.labelSecondaryVariant else tint,
                                style = MusicTheme.typography.buttonPrimary)
                        }
                    }
                }
                if (!busy) QuietAction(if (editing) "返回结果" else "稍后再说") {
                    if (editing) {
                        editing = false
                        error = null
                    } else close()
                }
            }
        }
    }) {
        val colors = COUITheme.colorScheme
        key(result, terminal) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Badge(if (item.channel == "ci") "CI 投票" else "全渠道投票")
                    if (item.pinned) Badge("置顶")
                    item.endsAt?.let { Badge("截止 " + localDeadline(it)) }
                    if (!estimated) item.counts?.let { Badge("已有 ${it.total} 人参与") }
                }
                Text(item.title, style = MusicTheme.typography.sectionTitle, color = colors.labelPrimary)
                when {
                    terminal -> Text(error!!.message, color = colors.error)
                    result -> PollResults(item, estimated)
                    else -> {
                        if (item.summary.isNotBlank()) PollText(item.summary, true)
                        if (item.detail.isNotBlank() && item.detail != item.summary) PollText(item.detail, false)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuietAction(label: String, action: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        Text(label, color = COUITheme.colorScheme.labelSecondaryVariant)
    }
}

private fun localDeadline(value: String): String = try {
    OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
} catch (_: java.time.format.DateTimeParseException) {
    value
}

@Composable
private fun Badge(label: String) {
    val tint = COUITheme.colorScheme.primary
    Text(label, modifier = Modifier.background(tint.copy(alpha = .09f), RoundedCornerShape(8.dp))
        .padding(horizontal = 8.dp, vertical = 4.dp), color = tint, style = MusicTheme.typography.bodyCompact)
}

@Composable
private fun PollResults(item: FeaturePoll, estimated: Boolean) {
    val colors = COUITheme.colorScheme
    val counts = item.counts
    Text("已投票 · 感谢你的反馈", color = colors.primary, style = MusicTheme.typography.bodyPrimary)
    if (estimated) Text("票数为本地预估", color = colors.labelSecondaryVariant)
    for (like in listOf(true, false)) {
        val mine = item.myVote == if (like) "like" else "dislike"
        val tint = if (like) colors.primary else colors.error
        val label = if (like) "支持" else "暂不需要"
        val votes = if (like) counts?.likes else counts?.dislikes
        val total = counts?.total ?: 0L
        val fraction = if (total > 0 && votes != null) votes.toFloat() / total else 0f
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (mine) "✓ $label · 我的选择" else label, color = if (mine) tint else colors.labelPrimary)
            if (votes != null) Text("$votes 票 · ${(fraction * 100).roundToInt()}%", color = colors.labelPrimary)
        }
        if (counts != null) {
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                .background(tint.copy(alpha = .12f))) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(tint))
            }
        }
    }
    if (counts == null) Text("暂无统计数据", color = colors.labelSecondaryVariant)
}

private val inlineMarkup = Regex("""\*\*(.+?)\*\*|`([^`]+)`""")
private val bullet = Regex("""^\s*[-*+]\s+""")

internal fun pollMarkdown(source: String): AnnotatedString = buildAnnotatedString {
    source.lineSequence().forEachIndexed { index, raw ->
        if (index > 0) append('\n')
        val line = raw.replaceFirst(bullet, "•  ")
        var cursor = 0
        inlineMarkup.findAll(line).forEach { match ->
            append(line.substring(cursor, match.range.first))
            val bold = match.groups[1] != null
            val span = if (bold) SpanStyle(fontWeight = FontWeight.Bold)
                else SpanStyle(fontFamily = FontFamily.Monospace, background = Color.Gray.copy(alpha = .14f))
            withStyle(span) { append(match.groupValues[if (bold) 1 else 2]) }
            cursor = match.range.last + 1
        }
        append(line.substring(cursor))
    }
}

@Composable
private fun PollText(source: String, summary: Boolean) {
    val colors = COUITheme.colorScheme
    val style = if (summary) MusicTheme.typography.bodyPrimary else MusicTheme.typography.bodySecondary
    BasicText(remember(source) { pollMarkdown(source) },
        style = style.copy(color = if (summary) colors.labelPrimary else colors.labelSecondaryVariant))
}
