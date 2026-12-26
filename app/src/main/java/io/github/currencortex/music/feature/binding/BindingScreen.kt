package io.github.currencortex.music.feature.binding

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.github.currencortex.music.R
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.*
import io.github.currencortex.music.ui.component.LocalMusicPageActive
import io.github.currencortex.music.ui.component.MusicPlaceholder
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.collectAsPageState
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.*

fun qrPixels(url: String, size: Int = 512): IntArray {
    val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size,
        mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.CHARACTER_SET to "UTF-8"))
    return IntArray(size * size) { index -> if (matrix[index % size, index / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
}

@Composable
internal fun BindingScreen(vm: BindingViewModel, page: AccountPage, onCurrentMusicLogin: () -> Unit) {
    val platform = MusicPlatform.NETEASE
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun finishInput() { focus.clearFocus(); keyboard?.hide() }
    val state by vm.state.collectAsPageState()
    val membership by vm.membership.collectAsPageState()
    val medals by vm.medals.collectAsPageState()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val projectSync by vm.container.bindingRepository.projectBindingSync.collectAsStateWithLifecycle()
    val musicSettings by vm.container.musicSettings.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    val tasksEnabled by vm.container.neteaseTasksEnabled.collectAsStateWithLifecycle()
    val taskScope = rememberCoroutineScope()
    val sessionRevision by vm.container.accountRepository.sessionRevision.collectAsStateWithLifecycle()
    val hasProjectAccount = account.account != null && vm.hasProjectAccount
    val canLoginNetease = vm.container.nativeNetease != null || hasProjectAccount
    var qr by rememberSaveable(account.account?.id, musicSettings.server, sessionRevision) { mutableStateOf(true) }
    var generation by remember { mutableIntStateOf(0) }
    var phone by rememberSaveable(account.account?.id, musicSettings.server, sessionRevision) { mutableStateOf("") }
    var country by rememberSaveable(account.account?.id, musicSettings.server, sessionRevision) { mutableStateOf("86") }
    var captcha by remember(account.account?.id, musicSettings.server, sessionRevision) { mutableStateOf("") }
    val binding = state.binding
    val neteaseSession by vm.container.neteaseSessions.state.collectAsStateWithLifecycle()
    val local = neteaseSession.loggedIn
    var unbind by remember(binding?.profile?.uid, local, sessionRevision) { mutableStateOf(false) }
    var reauthenticate by rememberSaveable(account.account?.id, musicSettings.server, sessionRevision, binding?.stale) {
        mutableStateOf(binding?.stale == true)
    }
    val loginVisible = canLoginNetease && (reauthenticate || binding?.bound == false || state.qrUrl != null ||
        (binding == null && !state.loading && state.error != null))
    val owner = LocalLifecycleOwner.current
    val active = LocalMusicPageActive.current
    val activity = LocalActivity.current
    DisposableEffect(vm, activity) {
        onDispose { if (activity?.isChangingConfigurations != true) vm.clearQr() }
    }
    LaunchedEffect(vm, owner, active, qr, loginVisible, generation, account.account?.id, musicSettings.server, sessionRevision) {
        if (!qr || !loginVisible) vm.clearQr()
        else if (active) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.qrSession()
            awaitCancellation()
        }
    }
    var handledRevision by rememberSaveable { mutableIntStateOf(state.loginRevision) }
    LaunchedEffect(state.loginRevision) {
        if (handledRevision != state.loginRevision) {
            handledRevision = state.loginRevision
            captcha = ""
            reauthenticate = false
        }
    }
    val bitmap by produceState<Bitmap?>(null, state.qrUrl) {
        val url = state.qrUrl
        value = null
        if (url != null) value = withContext(Dispatchers.Default) {
            Bitmap.createBitmap(qrPixels(url), 512, 512, Bitmap.Config.ARGB_8888)
        }
    }
    val cancelLogin: (() -> Unit)? = if (canLoginNetease && binding?.bound == true && reauthenticate) ({
        finishInput()
        captcha = ""
        vm.clearQr()
        reauthenticate = false
    }) else null
    page.Content("binding_page", busy, cancelLogin) {
        if (!canLoginNetease && binding?.bound != true) item {
            SettingsGroup(Modifier.fillMaxWidth().testTag("binding_currentmusic_required")) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                        Text(stringResource(R.string.music_account_project_login), style = MusicTheme.typography.dialogTitle)
                        Text(stringResource(R.string.music_account_netease_requires_project),
                            style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant,
                            modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                    }
                    GlassActionButton("注册 / 登录 CurrentMusic", onCurrentMusicLogin, primary = true,
                        modifier = Modifier.fillMaxWidth().testTag("binding_currentmusic_login"))
                }
            }
        }
        if (canLoginNetease && state.loading && state.binding == null) item {
            SettingsGroup(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MusicPlaceholder(Modifier.fillMaxWidth(.65f).height(24.dp))
                    MusicPlaceholder(Modifier.fillMaxWidth(.9f).height(14.dp))
                    Text(if (hasProjectAccount) "正在检查绑定…" else "正在检查登录状态…",
                        style = MusicTheme.typography.trackSubtitle,
                        color = COUITheme.colorScheme.labelSecondaryVariant)
                }
            }
        }
        if (canLoginNetease) state.error?.let { error -> item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AccountNotice(error, error = true)
                GlassActionButton(stringResource(R.string.music_account_retry), vm::reload, enabled = !busy, fillWidth = false)
            }
        } }
        if (loginVisible) item {
            AccountLoginCard(Modifier.testTag("binding_login_card")) {
                SettingsSegmentedControl(
                    listOf(stringResource(R.string.music_account_qr_method), stringResource(R.string.music_account_sms_method)),
                    if (qr) 0 else 1, { finishInput(); qr = it == 0 }, enabled = !busy, tag = "binding_method",
                )
                if (qr) {
                    val phase = if (state.qrUrl != null && bitmap == null) ScanPhase.Loading else state.phase
                    AccountQrLogin(platform.label, LoginQr(phase, bitmap.takeIf { state.qrUrl != null }, state.qrMessage),
                        "binding_qr", "binding_qr_status", "refresh_binding_qr", { vm.clearQr(); generation++ },
                        enabled = !busy)
                } else {
                    val validPhone = phone.length >= 5 && country.isNotBlank()
                    AccountSmsForm(platform, phone, { phone = it.filter(Char::isDigit).take(15) },
                        captcha, { captcha = it.filter(Char::isDigit).take(8) }, state.codeUntil, busy,
                        canSend = validPhone, canSubmit = validPhone && captcha.isNotBlank(),
                        onSend = { vm.code(phone, country) }, onSubmit = { finishInput(); vm.phone(phone, captcha, country) },
                        country = country, onCountryChange = { country = it.filter(Char::isDigit).take(4) }) {
                        if (state.codeFailed) {
                            SettingsHint("若已收到短信，可直接填写。未收到可等倒计时结束后尝试备用发送。")
                            var ready by remember(state.codeUntil) { mutableStateOf(false) }
                            LaunchedEffect(state.codeUntil) {
                                delay((state.codeUntil - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                                ready = true
                            }
                            GlassActionButton("备用发送验证码", { vm.code(phone, country, alternate = true) },
                                Modifier.testTag("send_binding_code_alternate"), enabled = validPhone && !busy && ready)
                        }
                    }
                }
            }
        }
        if (binding?.bound == true && !loginVisible) {
            item {
                BindingAccountCard(binding, busy, local, membership,
                    onRelogin = if (canLoginNetease) ({ finishInput(); qr = true; reauthenticate = true }) else onCurrentMusicLogin,
                    onUnbind = { unbind = true }, onMembershipRetry = vm::reloadMembership)
            }
            item { BindingTools(vm, binding, busy, musicSettings.neteaseMainLibrary || local) }
        }
        if (busy) item { AccountNotice("正在处理，请稍候…") }
        message?.let { value -> item { AccountNotice(value, Modifier.testTag("binding_result")) } }
        if (hasProjectAccount) item {
            SettingsGroup(Modifier.testTag("binding_project_sync")) {
                SettingsPreference("同步至 CurrentMusic", "网易云登录态会通过 HTTPS 同步至当前服务器，供同一账号的网页端和 App 使用。")
                if (local) {
                    SettingsDivider()
                    SettingsPreference(when {
                        projectSync.syncing -> "正在同步绑定…"
                        projectSync.synced -> "绑定已同步"
                        else -> "绑定尚未同步"
                    }, projectSync.error ?: if (!projectSync.synced && !projectSync.syncing) "本机登录已保留，可手动重试同步。" else null,
                        modifier = Modifier.testTag("binding_project_sync_status"), trailing = {
                            if (projectSync.synced) SettingsSelectionCheck(true)
                            else GlassActionButton("同步绑定", vm::syncProjectBinding,
                                Modifier.testTag("binding_project_sync_retry"),
                                enabled = !busy && !projectSync.syncing, fillWidth = false)
                        })
                }
            }
        }
        if (binding?.bound == true && !loginVisible && !binding.stale && medals.ownerId == binding.profile?.uid) {
            item { BindingMedalsCard(medals, vm::reloadMedals) }
        }
        item {
            SettingsGroup(Modifier.fillMaxWidth()) {
                CardListGroup {
                    if (vm.container.nativeNetease != null) item {
                        SettingsToggle("网易云任务", tasksEnabled == true, { enabled ->
                            taskScope.launch {
                                val result = io.github.currencortex.music.core.network.appResult {
                                    vm.container.neteaseTaskPreferences.enable(enabled)
                                }
                                if (result is io.github.currencortex.music.core.network.AppResult.Failure)
                                    vm.container.errorNotices.show(result.message)
                            }
                        }, Modifier.testTag("netease_tasks_enabled"),
                            summary = stringResource(R.string.music_account_tasks_summary), enabled = tasksEnabled != null)
                    }
                    item {
                        SettingsToggle("网易云作为主音乐库", musicSettings.neteaseMainLibrary,
                            vm::mainLibrary, Modifier.testTag("netease_main_library"),
                            summary = stringResource(R.string.music_account_library_summary), enabled = !busy)
                    }
                }
            }
            if (vm.container.nativeNetease != null) {
                val notice = when {
                    binding?.bound == true && local && hasProjectAccount -> "本机登录信息已加密保存，云端资产独立同步。"
                    binding?.bound == true && local -> "直连网易云音乐，本机登录信息已加密保存，无需 CurrentMusic 账号。"
                    binding?.bound == true -> "当前仅使用云端绑定，平台直连播放 VIP 歌曲和原版音效需在本机重新登录。"
                    else -> stringResource(R.string.music_account_netease_hint)
                }
                SettingsHint(notice, modifier = Modifier.testTag("netease_direct_notice"))
            }
        }
    }
    if (unbind) AccountLogoutDialog(platform, { unbind = false }, vm::unbind,
        message = when {
            local && hasProjectAccount -> stringResource(R.string.music_account_local_exit)
            local -> stringResource(R.string.music_account_logout_message, platform.label)
            else -> stringResource(R.string.music_account_cloud_unlink)
        },
        unlink = !local, confirmTag = "confirm_unbind")
}
