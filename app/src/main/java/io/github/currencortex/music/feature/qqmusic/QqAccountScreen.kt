package io.github.currencortex.music.feature.qqmusic

import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.qqmusic.QqLoginCapabilities
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.*
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicTextAction
import io.github.currencortex.music.ui.component.nativeui.*
import kotlinx.coroutines.launch

@Composable
internal fun QqAccountScreen(container: AppContainer, page: AccountPage, cooldown: MutableLongState) {
    val platform = MusicPlatform.QQ_MUSIC
    val repository = container.qqMusic
    val account by repository.state.collectAsStateWithLifecycle()
    val revision by container.accountRepository.sessionRevision.collectAsStateWithLifecycle()
    val settings by container.musicSettings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var channel by rememberSaveable { mutableStateOf("") }
    var capabilities by remember { mutableStateOf<QqLoginCapabilities?>(null) }
    var channelsLoading by remember { mutableStateOf(true) }
    var channelsError by remember { mutableStateOf<String?>(null) }
    var channelRetry by remember { mutableIntStateOf(0) }
    var generation by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var relogin by rememberSaveable(account.revision) { mutableStateOf(false) }
    var confirmLogout by remember(account.revision) { mutableStateOf(false) }
    var libraryCount by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var vipLevel by remember(account.revision) { mutableStateOf("") }
    var phoneNumber by rememberSaveable { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }
    var codeUntil by cooldown
    var securityUrl by remember { mutableStateOf<String?>(null) }
    var showSecurityWebView by remember { mutableStateOf(false) }
    val canLogin = repository.directMode
    val loginVisible = canLogin && (!account.loggedIn || relogin)
    val availableChannels = capabilities?.usableChannels.orEmpty().sortedBy { it.id == "phone" }
    fun action(success: String? = null, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                when (val result = appResult(block)) {
                    is AppResult.Success -> notice = success
                    is AppResult.Failure -> error = result.message
                }
            } finally { busy = false }
        }
    }

    LaunchedEffect(settings.server, channelRetry, loginVisible) {
        if (!loginVisible) return@LaunchedEffect
        channelsLoading = true
        channelsError = null
        when (val result = appResult { repository.channels() }) {
            is AppResult.Success -> {
                capabilities = result.value
                val available = result.value.usableChannels
                if (available.none { it.id == channel }) {
                    channel = available.firstOrNull { it.id != "phone" }?.id ?: result.value.defaultChannelId.orEmpty()
                }
            }
            is AppResult.Failure -> {
                capabilities = null
                channel = ""
                channelsError = result.message
            }
        }
        channelsLoading = false
    }
    LaunchedEffect(revision, settings.server, account.revision, account.loggedIn) {
        if (!account.loggedIn) return@LaunchedEffect
        when (val result = appResult { repository.status() }) {
            is AppResult.Success -> Unit
            is AppResult.Failure -> if (canLogin) error = result.message
        }
        if (account.loggedIn && account.avatar.isBlank()) appResult { repository.profile() }
        vipLevel = when (val result = appResult { repository.vipLevel() }) {
            is AppResult.Success -> result.value
            is AppResult.Failure -> "unknown"
        }
    }
    LaunchedEffect(revision, settings.server, account.revision, account.loggedIn) {
        libraryCount = 0
        if (!account.loggedIn) return@LaunchedEffect
        when (val result = appResult { repository.playlists().size }) {
            is AppResult.Success -> libraryCount = result.value
            is AppResult.Failure -> Unit
        }
    }
    val cancelled = stringResource(R.string.music_account_qr_cancelled)
    val failed = stringResource(R.string.music_account_qr_error)
    val qr = rememberLoginQr(
        request = if (loginVisible && !channelsLoading && channel != "phone" && availableChannels.any { it.id == channel })
            Triple(revision, settings.server, channel) else null,
        generation = generation,
        start = { repository.qrKey(channel) },
        image = { decodeQrImage(repository.qrImage(it)) },
        check = {
            when (repository.qrCheck(it)) {
                801 -> LoginQr(ScanPhase.Waiting)
                802 -> LoginQr(ScanPhase.Scanned)
                803 -> LoginQr(ScanPhase.Confirmed)
                800 -> LoginQr(ScanPhase.Unavailable)
                804 -> LoginQr(ScanPhase.Unavailable, message = cancelled)
                else -> LoginQr(ScanPhase.Unavailable, message = failed)
            }
        },
        release = repository::qrCancel,
        onSuccess = { relogin = false },
    )

    fun sendCode() {
        if (busy || SystemClock.elapsedRealtime() < codeUntil) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                when (val result = appResult { repository.sendPhoneCode(phoneNumber) }) {
                    is AppResult.Success -> when {
                        result.value.sent -> {
                            codeUntil = SystemClock.elapsedRealtime() + 60_000
                            securityUrl = null
                            notice = "验证码已发送，请注意查收"
                        }
                        result.value.securityUrl.isNotBlank() -> {
                            securityUrl = result.value.securityUrl
                            showSecurityWebView = true
                            notice = result.value.message.ifBlank { "请完成安全验证后重新获取验证码" }
                        }
                        else -> error = result.value.message.ifBlank { "验证码发送失败，请重试" }
                    }
                    is AppResult.Failure -> error = result.message
                }
            } finally {
                busy = false
            }
        }
    }
    fun resetLogin() {
        focus.clearFocus()
        smsCode = ""
        securityUrl = null
        showSecurityWebView = false
        error = null
        notice = null
        channel = ""
    }
    page.Content("qq_account", busy, if (relogin) ({ resetLogin(); relogin = false }) else null) {
        if (loginVisible) item {
            AccountLoginCard(Modifier.testTag("qq_login_card")) {
                when {
                    channelsLoading -> SettingsHint("正在读取可用登录方式…")
                    channelsError != null || availableChannels.isEmpty() -> {
                        SettingsHint(channelsError ?: "当前没有可用的登录方式", error = true)
                        GlassActionButton(stringResource(R.string.music_account_retry), { channelRetry++ })
                    }
                    else -> {
                        if (availableChannels.size > 1) {
                            SettingsSegmentedControl(
                                availableChannels.map { channelLabel(it.id) },
                                availableChannels.indexOfFirst { it.id == channel }.coerceAtLeast(0),
                                { selected ->
                                    focus.clearFocus()
                                    channel = availableChannels[selected].id
                                    error = null
                                    notice = null
                                    securityUrl = null
                                },
                                tag = "qq_login_channel", enabled = !busy,
                            )
                        }
                        if (channel == "phone") {
                            val validPhone = phoneNumber.count(Char::isDigit) >= 6
                            AccountSmsForm(platform, phoneNumber, {
                                phoneNumber = it.filter { ch -> ch in '0'..'9' || ch == '+' || ch == ' ' || ch == '-' }.take(20)
                                error = null
                            }, smsCode, { smsCode = it.filter { ch -> ch in '0'..'9' }.take(6); error = null },
                                codeUntil, busy, canSend = validPhone, canSubmit = validPhone && smsCode.length >= 4,
                                onSend = ::sendCode, onSubmit = {
                                    action("QQ 音乐登录成功") {
                                        repository.loginWithPhone(phoneNumber, smsCode)
                                        resetLogin()
                                        relogin = false
                                    }
                                }) {
                                if (!securityUrl.isNullOrBlank()) GlassActionButton("前往安全验证",
                                    { showSecurityWebView = true }, Modifier.testTag("qq_phone_security_verify"), enabled = !busy)
                            }
                            SettingsHint("请使用已在 QQ 音乐绑定 QQ 或微信的手机号。")
                        } else {
                            AccountQrLogin(channelLabel(channel), qr, "qq_login_qr", "qq_login_status",
                                "refresh_qq_qr", { generation++ })
                        }
                    }
                }
            }
        }
        if (account.loggedIn && !loginVisible) {
            item {
                AccountProfileCard(
                    name = account.nickname.ifBlank { platform.label }, avatar = account.avatar,
                    identifier = account.uin.takeIf(String::isNotBlank)?.let { "QQ $it" }.orEmpty(),
                    membership = when (vipLevel) {
                        "super" -> "超级会员"
                        "green" -> "绿钻会员"
                        "free" -> "免费账号"
                        "" -> null
                        else -> "会员状态暂无法确认"
                    },
                    busy = busy, onRelogin = { resetLogin(); relogin = true }, onLogout = { confirmLogout = true },
                    reloginTag = "relogin_qq", logoutTag = "logout_qq", modifier = Modifier.testTag("qq_account_card"),
                )
            }
            item {
                AccountTools(
                    busy, onCheck = { action("QQ 音乐登录状态正常") { repository.status() } },
                    onRenew = { action("QQ 音乐登录会话已续期") { repository.refresh() } },
                    libraryAction = stringResource(R.string.music_account_sync_library),
                    librarySummary = if (libraryCount > 0) pluralStringResource(R.plurals.music_account_qq_count,
                        libraryCount, libraryCount) else null,
                    libraryModifier = Modifier.testTag("refresh_qq_library"),
                    onLibrary = {
                        action("QQ 音乐库已刷新") {
                            libraryCount = repository.playlists().size
                            repository.likedSongs(fresh = true)
                        }
                    },
                )
            }
        }
        error?.let { item { AccountNotice(it, error = true) } }
        notice?.let { item { AccountNotice(it) } }
        if (canLogin) item { SettingsHint(stringResource(R.string.music_account_qq_hint), Modifier.testTag("qq_project_sync")) }
    }
    if (showSecurityWebView && !securityUrl.isNullOrBlank()) {
        val targetUrl = securityUrl.orEmpty()
        MusicDialog("安全验证", { showSecurityWebView = false }, alignContent = false) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        getSettings().javaScriptEnabled = true
                        getSettings().domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val scheme = request?.url?.scheme?.lowercase()
                                if (scheme == "qqmusic") {
                                    showSecurityWebView = false
                                    notice = "安全验证已返回，请重新点击「获取验证码」"
                                    return true
                                }
                                return scheme != "https" && scheme != "http"
                            }
                        }
                        if (targetUrl.startsWith("https://") || targetUrl.startsWith("http://")) {
                            loadUrl(targetUrl)
                        }
                    }
                },
                onRelease = { it.destroy() },
                modifier = Modifier.fillMaxWidth().height(360.dp),
            )
            MusicTextAction("已完成验证，重新获取验证码", { showSecurityWebView = false })
        }
    }
    if (confirmLogout) AccountLogoutDialog(platform, { confirmLogout = false }, {
        resetLogin()
        action { repository.logout() }
    })
}

@Composable
private fun channelLabel(channel: String): String = when (channel) {
    "phone" -> stringResource(R.string.music_account_sms_method)
    "qq" -> "QQ"
    "wechat" -> "微信"
    "qqmusic" -> "QQ 音乐"
    else -> channel
}
