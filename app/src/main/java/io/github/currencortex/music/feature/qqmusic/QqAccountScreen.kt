package io.github.currencortex.music.feature.qqmusic

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.qqmusic.QqLoginCapabilities
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import kotlinx.coroutines.*
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.currencortex.music.feature.binding.BindingAction

@Composable internal fun QqAccountScreen(container: AppContainer, onBack: () -> Unit, navigate: (String) -> Unit) {
    val repository = container.qqMusic
    val account by repository.state.collectAsStateWithLifecycle()
    val project by container.accountRepository.state.collectAsStateWithLifecycle()
    val revision by container.accountRepository.sessionRevision.collectAsStateWithLifecycle()
    val settings by container.musicSettings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val pageActive = LocalMusicPageActive.current
    var channel by rememberSaveable { mutableStateOf("") }
    var capabilities by remember { mutableStateOf<QqLoginCapabilities?>(null) }
    var channelsLoading by remember { mutableStateOf(false) }
    var channelsError by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    var qrImage by remember { mutableStateOf("") }
    var qrStatus by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loginRequested by rememberSaveable { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    var libraryCount by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var statusChecked by remember { mutableStateOf(false) }
    var vipLevel by remember { mutableStateOf("") }
    var phoneNumber by rememberSaveable { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }
    var codeUntil by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var securityUrl by remember { mutableStateOf<String?>(null) }
    var showSecurityWebView by remember { mutableStateOf(false) }
    val canLogin = repository.directMode
    val availableChannels = capabilities?.usableChannels.orEmpty()
    LaunchedEffect(codeUntil) {
        now = SystemClock.elapsedRealtime()
        while (now < codeUntil) {
            delay(1_000)
            now = SystemClock.elapsedRealtime()
        }
    }
    fun action(success: String? = null, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                when (val result = appResult(block)) {
                    is AppResult.Success -> notice = success
                    is AppResult.Failure -> error = result.message
                }
            } finally { busy = false }
        }
    }
    LaunchedEffect(settings.server) {
        channelsLoading = true
        channelsError = null
        when (val result = appResult { repository.channels() }) {
            is AppResult.Success -> {
                capabilities = result.value
                val available = result.value.usableChannels
                if (available.none { it.id == channel }) channel = result.value.defaultChannelId.orEmpty()
                if (channel.isBlank()) loginRequested = false
            }
            is AppResult.Failure -> {
                capabilities = null
                channel = ""
                loginRequested = false
                channelsError = result.message
            }
        }
        channelsLoading = false
    }
    LaunchedEffect(revision, settings.server, account.loggedIn) {
        error = null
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
    // Keep the QR session alive while the user briefly switches to the scanner app.
    LaunchedEffect(pageActive, canLogin, revision, settings.server, generation, channel, loginRequested) {
        qrImage = ""
        if (!loginRequested || channel == "phone") qrStatus = ""
        if (!canLogin || !pageActive || !loginRequested || channel.isBlank() || channel == "phone") return@LaunchedEffect
        var key: String? = null
        try {
            error = null
            qrStatus = "正在获取二维码…"
            val result = appResult {
                val current = repository.qrKey(channel)
                key = current
                qrImage = repository.qrImage(current)
                val scanHint = when (channel) {
                    "qqmusic" -> "请用 QQ 音乐 App 扫码并确认登录"
                    "qq" -> "请用手机 QQ App 扫码并确认登录"
                    "wechat" -> "请用微信 App 扫码并确认登录"
                    else -> "请使用对应 App 扫码并确认登录"
                }
                qrStatus = scanHint
                val terminalStatus = withTimeoutOrNull(180_000) {
                    var status: Int
                    do {
                        delay(2_000)
                        status = repository.qrCheck(current)
                        when (status) {
                            801 -> qrStatus = scanHint
                            802 -> qrStatus = "已扫码，请在手机上确认"
                        }
                    } while (status == 801 || status == 802)
                    status
                }
                qrImage = ""
                when (terminalStatus) {
                    803 -> {
                        qrStatus = "登录成功"
                        loginRequested = false
                    }
                    804 -> qrStatus = "已取消授权，点击重新获取"
                    null, 800 -> qrStatus = "二维码已过期，点击重新获取"
                    else -> qrStatus = "登录状态异常，点击重新获取"
                }
            }
            when (result) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> {
                    error = result.message
                    qrStatus = if (qrImage.isBlank()) "二维码获取失败，请重试" else "扫码登录失败，请重试"
                    qrImage = ""
                }
            }
        } finally {
            key?.let { pending -> withContext(NonCancellable) { withTimeoutOrNull(3_000) { appResult { repository.qrCancel(pending) } } } }
        }
    }
    val bitmap by produceState<android.graphics.Bitmap?>(null, qrImage) {
        value = if (qrImage.startsWith("data:image/")) withContext(Dispatchers.Default) {
            runCatching {
                val bytes = Base64.decode(qrImage.substringAfter(','), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        } else null
    }
    MusicSubpage("QQ 音乐账号", "qq_account", onBack) { inset ->
        SpringLazyColumn(Modifier.fillMaxSize(), contentPadding = musicScrollPadding(PaddingValues(16.dp, inset + 8.dp, 16.dp, 32.dp)),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (canLogin) item {
                SettingsGroup(Modifier.testTag("qq_project_sync")) {
                    SettingsPreference("QQ 音乐直连", "登录、搜索和播放请求直接发送至腾讯 QQ 音乐，不经 CurrentMusic 服务中转。")
                    SettingsDivider()
                    SettingsPreference(if (account.loggedIn) "本机登录态已保存" else "尚未登录 QQ 音乐",
                        trailing = { if (account.loggedIn) SettingsSelectionCheck(true) })
                }
            }
            if (account.loggedIn) item {
                SettingsGroup(Modifier.testTag("qq_account_card")) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (account.avatar.isNotBlank()) AsyncImage(account.avatar, "QQ 音乐头像",
                                Modifier.size(48.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                            else MusicCover("", Modifier.size(48.dp).clip(CircleShape))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(account.nickname.ifBlank { "QQ 音乐" }, fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("QQ 音乐账号 · ${account.uin}", fontSize = 12.sp,
                                    color = COUITheme.colorScheme.labelPrimary.copy(alpha = .5f))
                            }
                            Text("已登录", Modifier.clip(RoundedCornerShape(50))
                                .background(COUITheme.colorScheme.primary.copy(alpha = .08f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                fontSize = 11.sp, color = COUITheme.colorScheme.primary)
                        }
                        Text("已直接连接 QQ 音乐我喜欢与歌单${if (libraryCount > 0) " · $libraryCount 个歌单" else ""}",
                            fontSize = 12.sp, color = COUITheme.colorScheme.labelPrimary.copy(alpha = .5f))
                        if (vipLevel.isNotBlank()) Text(when (vipLevel) {
                            "super" -> "超级会员"
                            "green" -> "绿钻会员"
                            "free" -> "免费账号"
                            else -> "会员状态暂无法确认"
                        }, Modifier.clip(RoundedCornerShape(8.dp))
                            .background(androidx.compose.ui.graphics.Color(0xFF9A7529).copy(alpha = .10f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                            fontSize = 12.sp, color = androidx.compose.ui.graphics.Color(0xFF9A7529))
                        GlassActionButton("刷新 QQ 音乐库", {
                            action("QQ 音乐库已刷新") {
                                libraryCount = repository.playlists().size
                                repository.likedSongs(fresh = true)
                            }
                        }, Modifier.fillMaxWidth().testTag("refresh_qq_library"), primary = true, enabled = !busy)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            BindingAction("检查登录态", {
                                statusChecked = true
                                action("QQ 音乐登录态正常") { repository.status() }
                            }, Modifier.weight(1f), !busy, fillWidth = true)
                            BindingAction("续期登录态", {
                                action("QQ 音乐登录会话已续期") { repository.refresh() }
                            }, Modifier.weight(1f), !busy, fillWidth = true)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            BindingAction("重新登录", { loginRequested = true; generation++ },
                                Modifier.weight(1f).testTag("relogin_qq"), !busy, fillWidth = true)
                            BindingAction("退出", { confirmLogout = true },
                                Modifier.weight(1f).testTag("logout_qq"), !busy, destructive = true, fillWidth = true)
                        }
                    }
                }
            }
            error?.let { item { SettingsHint(it) } }
            notice?.let { item { SettingsHint(it) } }
            if (canLogin && (!account.loggedIn || loginRequested)) item {
                SettingsGroup {
                    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        when {
                            channelsLoading -> Text("正在读取可用登录方式…", fontSize = 14.sp)
                            channelsError != null -> SettingsHint(channelsError.orEmpty(), error = true)
                            availableChannels.isEmpty() -> SettingsHint(
                                if (capabilities?.configured == false)
                                    "当前服务器未配置 QQ 音乐登录，请联系服务管理员。"
                                else "当前服务器没有可用的登录方式，请联系服务管理员。",
                                error = true,
                            )
                            else -> {
                                if (availableChannels.size > 1) {
                                    MusicCategoryTabs(
                                        availableChannels.map { it.id to channelLabel(it.id) },
                                        channel,
                                        { selected ->
                                            channel = selected
                                            error = null
                                            notice = null
                                            securityUrl = null
                                            if (selected != "phone" && loginRequested) generation++
                                        },
                                        "qq_login_channel",
                                    )
                                }
                                if (channel == "phone") {
                                    val phoneDigits = phoneNumber.filter(Char::isDigit)
                                    val canSendCode = phoneDigits.length >= 6 && !busy && now >= codeUntil
                                    val canSubmitPhone = phoneDigits.length >= 6 && smsCode.length >= 4 && !busy
                                    fun submitPhoneLogin() {
                                        if (!canSubmitPhone) return
                                        action("QQ 音乐登录成功") {
                                            repository.loginWithPhone(phoneNumber, smsCode)
                                            smsCode = ""
                                            loginRequested = false
                                            securityUrl = null
                                        }
                                    }
                                    Text(
                                        "使用已绑定 QQ 或微信的手机号验证码登录。",
                                        fontSize = 13.sp,
                                        color = COUITheme.colorScheme.labelSecondaryVariant,
                                    )
                                    TextField(
                                        phoneNumber,
                                        {
                                            phoneNumber = it.filter { ch -> ch in '0'..'9' || ch == '+' || ch == ' ' || ch == '-' }.take(20)
                                            error = null
                                        },
                                        label = "手机号",
                                        singleLine = true,
                                        enabled = !busy,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                                        modifier = Modifier.fillMaxWidth().testTag("qq_phone_input"),
                                    )
                                    TextField(
                                        smsCode,
                                        {
                                            smsCode = it.filter { ch -> ch in '0'..'9' }.take(6)
                                            error = null
                                        },
                                        label = "短信验证码",
                                        singleLine = true,
                                        enabled = !busy,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { submitPhoneLogin() }),
                                        modifier = Modifier.fillMaxWidth().testTag("qq_phone_code_input"),
                                    )
                                    GlassActionButton(
                                        if (codeUntil > now) "${(codeUntil - now + 999) / 1000}s 后重发" else "获取验证码",
                                        {
                                            if (!canSendCode) return@GlassActionButton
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
                                        },
                                        Modifier.fillMaxWidth().testTag("qq_phone_send_code"),
                                        enabled = canSendCode,
                                    )
                                    if (!securityUrl.isNullOrBlank()) {
                                        BindingAction(
                                            "前往安全验证",
                                            { showSecurityWebView = true },
                                            Modifier.fillMaxWidth().testTag("qq_phone_security_verify"),
                                            enabled = !busy,
                                            fillWidth = true,
                                        )
                                    }
                                    GlassActionButton(
                                        "登录 QQ 音乐",
                                        ::submitPhoneLogin,
                                        Modifier.fillMaxWidth().testTag("qq_phone_submit"),
                                        primary = true,
                                        enabled = canSubmitPhone,
                                    )
                                    SettingsHint("手机号需已在 QQ 音乐 App 绑定 QQ 或微信账号；登录凭证仅保存在本机。")
                                } else {
                                    if (!loginRequested) GlassActionButton(
                                        "获取登录二维码",
                                        { loginRequested = true; generation++ },
                                        primary = true,
                                        enabled = channel.isNotBlank(),
                                    )
                                    bitmap?.let {
                                        Image(it.asImageBitmap(), "QQ 音乐登录二维码", Modifier.size(232.dp).testTag("qq_login_qr"))
                                    }
                                    if (bitmap == null && qrImage.isNotBlank() && !qrImage.startsWith("data:"))
                                        AsyncImage(qrImage, "QQ 音乐登录二维码", Modifier.size(232.dp))
                                    if (qrStatus.isNotBlank()) Text(qrStatus, fontSize = 14.sp)
                                    if (loginRequested) MusicTextAction("重新获取二维码", { generation++ })
                                    SettingsHint("扫码授权只保存在本机，播放与收藏直接使用你自己的 QQ 音乐权限。")
                                }
                            }
                        }
                    }
                }
            }
            item { SettingsHint("切换音乐平台会保留两边的账号与收藏。QQ 音乐会员及地区限制以账号实际权限为准。") }
        }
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
    if (confirmLogout) MusicDialog("退出 QQ 音乐？", { confirmLogout = false }) {
        Text("下次使用个人音乐库时需要重新登录。")
        MusicTextAction("退出登录", {
            confirmLogout = false
            loginRequested = false
            action { repository.logout() }
        }, destructive = true, enabled = !busy)
    }
}

private fun channelLabel(channel: String): String = when (channel) {
    "phone" -> "手机号"
    "qq" -> "QQ 扫码"
    "wechat" -> "微信扫码"
    "qqmusic" -> "QQ 音乐扫码"
    else -> channel
}
