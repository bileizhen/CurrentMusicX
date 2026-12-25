package io.github.currencortex.music.feature.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.currencortex.music.data.profile.*
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable fun LevelsScreen(vm: LevelsViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.poll() } }
    LevelsPage(state, onBack, vm::refresh, vm::startTrial, vm::answer, vm::submit, vm::closeTrial)
}

@Composable internal fun LevelsPage(state: LevelsState, onBack: () -> Unit, refresh: () -> Unit,
    startTrial: () -> Unit, answer: (Int, Int) -> Unit, submit: () -> Unit, closeTrial: () -> Unit) {
    val trial = state.trial
    val list = rememberLazyListState()
    LaunchedEffect(trial, state.signedIn) { list.scrollToItem(0) }
    io.github.currencortex.music.ui.component.MusicSnackbarLoadError(state.error,
        active = io.github.currencortex.music.ui.component.LocalMusicPageActive.current,
        loading = state.loading, actionLabel = if (trial == null) "重试" else null,
        onAction = { refresh() })
    BackHandler(trial != null) { closeTrial() }
    MusicSubpage(if (trial == null) "等级与成长" else "等级试炼", "levels_screen",
        onBack = { if (trial != null) closeTrial() else onBack() }, actions = {
            if (trial == null && state.signedIn) MusicTextAction(if (state.loading) "更新中" else "刷新", refresh,
                enabled = !state.loading && !state.busy)
        }) { topInset ->
        SpringLazyColumn(Modifier.fillMaxSize().testTag("levels_list"), state = list, contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp, top = topInset + 12.dp, bottom = LocalMusicBottomInset.current + 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
            val rankFeatures = MusicTheme.typography.numericRank.fontFeatureSettings
            if (!state.signedIn) item { SettingsHint("登录 CurrentMusic 后查看等级与成长进度") }
            if (state.loading && state.progress == null) item { SettingsHint("正在获取等级…") }
            if (trial != null) {
                item { SettingsGroup { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                    Text("已完成 ${state.answers.count { it >= 0 }} / ${MusicTextFormat.valueWithUnit(trial.questions.size, "题")}",
                        style = MusicTheme.typography.subsectionTitle.copy(fontFeatureSettings = tabularFeatures))
                    state.rules?.trial?.let {
                        Text("满分 ${MusicTextFormat.valueWithUnit(it.maxScore, "分")}，${MusicTextFormat.valueWithUnit(it.passScore, "分")}及格。提交后可查看成绩。",
                            style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = tabularFeatures),
                            color = COUITheme.colorScheme.labelSecondaryVariant,
                            modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                    }
                } } }
                itemsIndexed(trial.questions) { index, question -> SettingsGroup {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                        Text("${index + 1}. ${question.prompt}",
                            style = MusicTheme.typography.subsectionTitle.copy(fontFeatureSettings = rankFeatures),
                            modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                        question.options.forEachIndexed { option, text ->
                            val selected = state.answers.getOrNull(index) == option
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected, enabled = !state.busy, role = Role.RadioButton, onClick = { answer(index, option) })
                                .testTag("trial_answer_${index}_$option").padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(if (selected) "●" else "○", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.primary)
                                Text(text, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth), style = MusicTheme.typography.bodySecondary)
                            }
                        }
                    }
                } }
                item { MusicTextAction(if (state.busy) "正在提交…" else "提交答案", submit,
                    Modifier.fillMaxWidth().testTag("submit_level_trial"), enabled = state.canSubmit) }
            } else {
                val progress = state.progress
                val rules = state.rules
                if (progress != null) item { SettingsGroup {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                        Text(userLevelLabel(progress.level).orEmpty(), Modifier.testTag("current_user_level"),
                            style = MusicTheme.typography.numericStat, color = COUITheme.colorScheme.primary)
                        Text("累计 ${MusicTextFormat.valueWithUnit(progress.points, "积分")}",
                            Modifier.testTag("current_user_points"),
                            style = MusicTheme.typography.sectionTitle.copy(fontFeatureSettings = tabularFeatures))
                        rules?.let {
                            val next = it.next(progress)
                            Text(if (progress.level == it.trial.plusLevel) "已通过等级试炼"
                                else if (next == null) "已达到常规最高等级，可参加等级试炼"
                                else "距 ${userLevelLabel(next.level)} 还需 ${MusicTextFormat.valueWithUnit((next.points - progress.points).coerceAtLeast(0), "积分")}",
                                style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = tabularFeatures),
                                color = COUITheme.colorScheme.labelSecondaryVariant)
                        }
                    }
                } }
                state.result?.let { result -> item { SettingsGroup {
                    SettingsHint(MusicTextFormat.joinMetadata("试炼得分 ${result.score}", if (result.passed) "已通过" else "未通过，可再次挑战"),
                        modifier = Modifier.testTag("level_trial_result"))
                } } }
                if (rules != null && progress != null) {
                    item { SettingsListHeader("今日成长") }
                    item { SettingsGroup { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                        Text("每日最多 ${MusicTextFormat.valueWithUnit(rules.dailyMaximum, "分")}",
                            style = MusicTheme.typography.preferenceTitle.copy(fontFeatureSettings = tabularFeatures))
                        Text("按 ${if (rules.timeZone == "Asia/Shanghai") "北京时间" else rules.timeZone} 零点换日，同一账号各设备共享额度。",
                            style = COUITheme.textStyles.description.copy(fontFeatureSettings = tabularFeatures),
                            color = COUITheme.colorScheme.labelSecondaryVariant,
                            modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                        if (rules.pointSources.any { it.id == "listen" })
                            Text("有效收听满 ${MusicTextFormat.valueWithUnit(rules.listenSeconds, "秒")}后计分，同一歌曲每天计一次。积分同步后更新。",
                                style = COUITheme.textStyles.description.copy(fontFeatureSettings = tabularFeatures),
                                color = COUITheme.colorScheme.labelSecondaryVariant,
                                modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                    } } }
                    items(rules.pointSources, key = { "points-${it.id}" }) { source -> SettingsGroup {
                        SettingsPreference(pointSourceLabel(source.id),
                            MusicTextFormat.joinMetadata(
                                "每次 ${MusicTextFormat.valueWithUnit(source.points, "分")}",
                                "今日 ${progress.today[source.id] ?: 0} / ${MusicTextFormat.valueWithUnit(source.dailyLimit, "次")}",
                            ))
                    } }
                    item { SettingsListHeader("等级规则") }
                    item { SettingsGroup { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                        rules.levels.sortedBy { it.level }.forEach {
                            Text(MusicTextFormat.joinMetadata(userLevelLabel(it.level), MusicTextFormat.valueWithUnit(it.points, "积分")),
                                style = MusicTheme.typography.bodySecondary.copy(fontFeatureSettings = tabularFeatures))
                        }
                    } } }
                    item { SettingsGroup { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                        Text("${userLevelLabel(rules.trial.plusLevel)} 试炼", style = MusicTheme.typography.preferenceTitle)
                        Text("达到 ${userLevelLabel(rules.trial.level)} 后参加，共 ${MusicTextFormat.valueWithUnit(rules.trial.questionCount, "题")}，${MusicTextFormat.valueWithUnit(rules.trial.passScore, "分")}及格。",
                            style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = tabularFeatures),
                            color = COUITheme.colorScheme.labelSecondaryVariant,
                            modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                        MusicTextAction(if (state.busy) "正在加载题目…" else "开始试炼", startTrial,
                            Modifier.testTag("start_level_trial"), enabled = state.canStartTrial)
                    } } }
                }
            }
        }
    }
}

private fun pointSourceLabel(id: String) = when (id) {
    "visit" -> "每日访问"
    "listen" -> "听歌"
    "post" -> "发布帖子"
    "comment" -> "评论他人的帖子"
    else -> id
}
