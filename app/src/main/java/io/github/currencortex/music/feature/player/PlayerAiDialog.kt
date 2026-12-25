package io.github.currencortex.music.feature.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.profile.PostAttachment
import io.github.currencortex.music.feature.update.MarkdownText
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun PlayerAiDialog(controller: PlayerAiController, onDismiss: () -> Unit, onCard: (PostAttachment) -> Unit) {
    val state by controller.state.collectAsState()
    val list = rememberLazyListState()
    LaunchedEffect(state.turns.lastOrNull()?.answer, state.turns.size) {
        if (state.turns.isNotEmpty()) list.animateScrollToItem(state.turns.lastIndex)
    }
    MusicDialog("问AI", onDismiss) {
        Text(state.song?.name.orEmpty(), style = MusicTheme.typography.subsectionTitle, color = COUITheme.colorScheme.labelPrimary, maxLines = 2)
        Text("仅在此弹窗回答，不发送到公共聊天室", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
        LazyColumn(Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 300.dp).testTag("player_ai_history"), state = list,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(state.turns) { turn -> Column(Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                Text(turn.question, color = COUITheme.colorScheme.primary, style = MusicTheme.typography.bodySecondary)
                if (turn.answer.isNotEmpty()) MarkdownText(turn.answer, compact = true, allowImages = false)
                else if (state.busy && turn == state.turns.last()) Text("正在思考…", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                turn.cards.forEach { card -> MusicAttachmentCard(card) { onCard(card) } }
            } }
        }
        if (state.turns.isEmpty()) MusicTextAction("这首歌的创作背景是什么？", { controller.draft("这首歌的创作背景是什么？") },
            Modifier.testTag("player_ai_suggestion"))
        state.error?.let { Text(it, color = COUITheme.colorScheme.error, style = MusicTheme.typography.bodyCompact) }
        TextField(state.draft, controller::draft, label = "关于这首歌，想问什么？",
            modifier = Modifier.fillMaxWidth().testTag("player_ai_input"), maxLines = 3)
        MusicDialogActions(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MusicDialogButton("关闭", onDismiss, Modifier.weight(1f))
            MusicDialogButton(if (state.busy) "回答中…" else "发送", controller::ask, Modifier.weight(1f).testTag("player_ai_send"),
                enabled = !state.busy && state.draft.isNotBlank())
        }
    }
}
