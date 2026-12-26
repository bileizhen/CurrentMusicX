package io.github.currencortex.music.feature.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.admin.*
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme

private val adminSorts = listOf("reg" to "最新注册", "reg_asc" to "最早注册", "name" to "昵称", "active" to "最近活跃",
    "sessions" to "在线设备", "likes" to "点赞", "plays" to "播放", "role" to "角色")

@Composable internal fun AdminSearch(state: AdminState, actions: AdminActions) {
    var query by rememberSaveable { mutableStateOf(state.query) }
    LaunchedEffect(state.query) { query = state.query }
    var sorting by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun search(value: String = query, sort: String = state.sort) {
        if (state.busy) return
        focus.clearFocus(); keyboard?.hide(); actions.search(value, sort)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        MusicSearchBar(query, { search() }, Modifier.fillMaxWidth(), onInput = {
            query = it
            if (it.isEmpty() && state.query.isNotEmpty()) search("")
        }, placeholder = "用户名、昵称、邮箱或手机号", inputTag = "admin_user_query", submitTag = "admin_search",
            clearTag = "admin_search_clear", onCancel = { query = ""; focus.clearFocus(); keyboard?.hide() })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (state.loading) "正在查找…" else MusicTextFormat.valueWithUnit(state.users?.total ?: 0, "位用户"),
                Modifier.weight(1f), style = MusicTheme.typography.numericCounter,
                color = COUITheme.colorScheme.labelSecondaryVariant)
            Row(Modifier.heightIn(min = 48.dp).clickable(enabled = !state.busy, role = Role.Button) {
                focus.clearFocus(); keyboard?.hide(); sorting = true
            }.testTag("admin_sort").padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(adminSorts.firstOrNull { it.first == state.sort }?.second ?: "排序", style = MusicTheme.typography.actionLink,
                    color = COUITheme.colorScheme.primary)
                Icon(MusicIcons.Sort, null, Modifier.size(16.dp), tint = COUITheme.colorScheme.primary)
            }
        }
    }
    if (sorting) MusicDialog("用户排序", { sorting = false }) {
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            adminSorts.forEach { (value, label) -> MusicDialogChoiceRow(label, state.sort == value, {
                sorting = false; search(query, value)
            }) }
        }
    }
}

internal fun LazyListScope.adminUsers(state: AdminState, actions: AdminActions, open: (AdminDestination) -> Unit) {
    val result = state.users ?: return
    if (result.users.isEmpty()) item { AdminEmpty("没有匹配的用户", "试试其他关键词，或查看全部账号", "清除搜索") { actions.search("", state.sort) } }
    items(result.users, key = { "user-${it.id}" }) { user -> SettingsGroup {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, enabled = !state.loading && !state.busy) { open(AdminDestination.User(user)) }
            .testTag("admin_manage_${user.id}").padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(COUITheme.colorScheme.primary.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
                Text(user.name.take(1).uppercase(), style = COUITheme.textStyles.headlineM, color = COUITheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                Text(user.name, style = COUITheme.textStyles.headlineXS, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("@${user.username}", style = MusicTheme.typography.trackSubtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = COUITheme.colorScheme.labelSecondaryVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (user.isAdmin || user.isSuper || user.isOwner) AdminBadge(adminRole(user))
                    if (user.disabled) AdminBadge("已禁用", warning = true)
                    if (user.sessions > 0) Text(MusicTextFormat.valueWithUnit(user.sessions, "台在线"), style = MusicTheme.typography.numericTimer, color = COUITheme.colorScheme.primary)
                }
            }
            Icon(MusicIcons.Forward, null, Modifier.size(16.dp), tint = COUITheme.colorScheme.labelSecondaryVariant)
        }
    } }
    if (result.total > 0 || state.offset > 0) item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        MusicTextAction("上一页", { actions.page(-1) }, Modifier.testTag("admin_previous_page"), enabled = !state.loading && !state.busy && state.offset > 0)
        Text("${state.offset / AdminRepository.PAGE_SIZE + 1} / ${((result.total + AdminRepository.PAGE_SIZE - 1) / AdminRepository.PAGE_SIZE).coerceAtLeast(1)}",
            style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
        MusicTextAction("下一页", { actions.page(1) }, Modifier.testTag("admin_next_page"),
            enabled = !state.loading && !state.busy && state.offset + AdminRepository.PAGE_SIZE < result.total)
    } }
}

internal fun LazyListScope.adminAnnouncements(state: AdminState, open: (AdminDestination) -> Unit) {
    val rows = state.announcements ?: return
    if (rows.isEmpty()) item { AdminEmpty("还没有公告", "发布后，用户将在客户端中看到公告。") }
    items(rows, key = { "announcement-${it.id}" }) { item ->
        val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
        SettingsGroup {
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button, enabled = !state.busy) { open(AdminDestination.Announcement(item)) }
                .testTag("admin_announcement_${item.id}").padding(18.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AdminBadge(if (item.removed) "已移除" else if (item.pinned) "置顶" else "生效中", warning = item.removed)
                    if (!item.canEdit) AdminBadge("只读")
                }
                Text(item.title, style = MusicTheme.typography.subsectionTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(item.body, style = MusicTheme.typography.bodyCompact, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = COUITheme.colorScheme.labelSecondaryVariant, modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(MusicTextFormat.joinMetadata(item.author, adminTime(item.createdAt)), Modifier.weight(1f),
                        style = COUITheme.textStyles.caption.copy(fontFeatureSettings = tabularFeatures),
                        color = COUITheme.colorScheme.labelSecondaryVariant)
                    Icon(MusicIcons.Forward, null, Modifier.size(16.dp))
                }
            }
        }
    }
}

internal fun LazyListScope.adminDevices(state: AdminState, confirm: (AdminConfirmation) -> Unit) {
    val sessions = state.sessions ?: return
    val groups = sessions.groupBy { it.user_id }.values.toList()
    item {
        Text(
            MusicTextFormat.joinMetadata(
                MusicTextFormat.valueWithUnit(groups.size, "位用户"),
                MusicTextFormat.valueWithUnit(sessions.size, "台设备"),
            ) + if (sessions.size >= 100) "（最多显示 ${MusicTextFormat.valueWithUnit(100, "台")}）" else "",
            Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
            style = MusicTheme.typography.numericCounter,
            color = COUITheme.colorScheme.labelSecondaryVariant,
        )
    }
    if (groups.isEmpty()) item { AdminEmpty("暂无在线设备", "新会话会在刷新后显示。") }
    items(groups, key = { "devices-${it.first().user_id}" }) { rows ->
        val first = rows.first()
        val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
        AdminExpandable(
            first.nickname.ifBlank { first.username },
            MusicTextFormat.joinMetadata("@${first.username}", MusicTextFormat.valueWithUnit(rows.size, "台设备")),
            "admin_devices_${first.user_id}",
        ) {
            rows.forEachIndexed { index, session ->
                if (index > 0) SettingsDivider(0.dp)
                Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                    Text(session.device, style = MusicTheme.typography.trackTitleCompact)
                    Text(
                        MusicTextFormat.joinMetadata(session.platform, "最近活跃 ${adminTime(session.last_seen)}"),
                        style = MusicTheme.typography.trackSubtitle.copy(fontFeatureSettings = tabularFeatures),
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                    )
                }
            }
            if (first.user_id == state.actor?.id) SettingsHint("当前账号，请在账号与安全中管理自己的登录。")
            else MusicTextAction("全部设备下线", { confirm(AdminConfirmation.Kick(first)) }, enabled = !state.loading && !state.busy, destructive = true)
        }
    }
}
internal fun adminRole(user: AdminUser) = if (user.isOwner) "站长" else if (user.isSuper) "超级管理员" else if (user.isAdmin) "管理员" else "普通用户"
