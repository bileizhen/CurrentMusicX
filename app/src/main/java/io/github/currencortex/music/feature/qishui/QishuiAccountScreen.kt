package io.github.currencortex.music.feature.qishui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.qishui.QishuiMembership
import io.github.currencortex.music.data.qishui.QishuiQrSession
import io.github.currencortex.music.data.qishui.QishuiQrStatus
import io.github.currencortex.music.ui.component.DecoratedAvatar
import io.github.currencortex.music.ui.component.LocalMusicBottomInset
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.SpringLazyColumn
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.currencortex.music.ui.component.nativeui.SettingsDivider
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsPreference
import io.github.currencortex.music.ui.component.nativeui.SettingsScrollLayout
import io.github.currencortex.music.ui.component.nativeui.SettingsTopBar
import io.github.currencortex.music.ui.component.nativeui.SettingsUiScope
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun decodeQrImage(value: String): Bitmap? = runCatching {
    val payload = value.substringAfter("base64,", value)
    val bytes = Base64.decode(payload, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()

@Composable
fun QishuiAccountScreen(container: AppContainer, onBack: (() -> Unit)?) {
    val repository = container.qishui
    val account by repository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val bottom = LocalMusicBottomInset.current
    var session by remember { mutableStateOf<QishuiQrSession?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }

    fun requestQr() {
        if (busy) return
        busy = true
        status = "正在获取抖音授权二维码…"
        scope.launch {
            when (val result = appResult { repository.startLogin() }) {
                is AppResult.Success -> {
                    session = result.value
                    bitmap = withContext(Dispatchers.Default) { decodeQrImage(result.value.imageUrl) }
                    status = if (bitmap == null) "二维码图片无法显示，请刷新" else "请使用抖音扫码并确认授权"
                }
                is AppResult.Failure -> {
                    session = null
                    bitmap = null
                    status = result.message
                }
            }
            busy = false
        }
    }

    LaunchedEffect(account.loggedIn, refresh) {
        if (!account.loggedIn && session == null && !busy) requestQr()
    }

    LaunchedEffect(session?.key) {
        val current = session ?: return@LaunchedEffect
        var waited = 0L
        while (waited < 5 * 60_000L) {
            delay(2_000)
            waited += 2_000
            when (val result = appResult { repository.pollLogin(current.key) }) {
                is AppResult.Success -> when (result.value.status) {
                    QishuiQrStatus.WAITING -> status = result.value.message.ifBlank { "等待扫码" }
                    QishuiQrStatus.SCANNED -> status = result.value.message.ifBlank { "已扫码，请在抖音中确认" }
                    QishuiQrStatus.CONFIRMED -> {
                        session = null
                        bitmap = null
                        status = "汽水音乐登录成功"
                        return@LaunchedEffect
                    }
                    QishuiQrStatus.EXPIRED -> {
                        session = null
                        bitmap = null
                        status = result.value.message.ifBlank { "二维码已过期，请刷新" }
                        return@LaunchedEffect
                    }
                    QishuiQrStatus.ERROR -> if (!result.value.transient) {
                        session = null
                        bitmap = null
                        status = result.value.message
                        return@LaunchedEffect
                    } else status = "${result.value.message}，二维码仍有效"
                }
                is AppResult.Failure -> status = "${result.message}，正在继续查询授权状态"
            }
        }
        session = null
        bitmap = null
        status = "二维码已过期，请刷新"
    }

    SettingsUiScope {
        SettingsScrollLayout(Modifier.fillMaxSize(), glassOverContent = false,
            topBar = { SettingsTopBar("汽水音乐账号", onBack) }) { topInset ->
            SpringLazyColumn(
                Modifier.fillMaxSize().testTag("qishui_account_page"),
                contentPadding = PaddingValues(start = 16.dp, top = topInset + 8.dp, end = 16.dp, bottom = 24.dp + bottom),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "account") {
                    SettingsGroup {
                        Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            DecoratedAvatar(account.avatar.ifBlank { null }, null, size = 64.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(if (account.loggedIn) account.nickname.ifBlank { "汽水音乐用户" } else "未登录",
                                    fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                                val description = if (account.loggedIn) when (account.membership) {
                                    QishuiMembership.SVIP -> "SVIP 账号"
                                    QishuiMembership.VIP -> "VIP 账号"
                                    QishuiMembership.MEMBER -> "会员账号 · 平台未返回等级"
                                    QishuiMembership.NONE -> "抖音授权账号"
                                } else "登录后同步我喜欢、最近播放和汽水歌单"
                                Text(description,
                                    fontSize = 13.sp, color = COUITheme.colorScheme.labelSecondaryVariant)
                                if (account.loggedIn && account.userId.isNotBlank()) {
                                    Text("汽水 ID · ${account.userId}", fontSize = 12.sp,
                                        color = COUITheme.colorScheme.labelSecondaryVariant)
                                }
                            }
                        }
                        if (account.loggedIn || account.authorizationError != null) {
                            SettingsDivider()
                            SettingsPreference("刷新账号状态", "检查汽水登录凭据", onClick = {
                                scope.launch {
                                    if (!account.loggedIn) {
                                        repository.clearAuthorizationError()
                                        status = "请使用下方二维码重新登录汽水音乐"
                                    } else status = when (val result = appResult { repository.loginStatus() }) {
                                        is AppResult.Success -> "账号状态已刷新"
                                        is AppResult.Failure -> result.message
                                    }
                                }
                            })
                            SettingsDivider()
                            SettingsPreference("退出汽水音乐", "移除本机保存的授权凭据", onClick = {
                                scope.launch {
                                    repository.logout()
                                    session = null
                                    bitmap = null
                                    status = "已退出汽水音乐账号"
                                    refresh++
                                }
                            })
                        }
                    }
                }
                if (!account.loggedIn) item(key = "login-card") {
                    SettingsGroup {
                        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("使用抖音扫码登录", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Box(Modifier.size(224.dp).clip(RoundedCornerShape(22.dp)).background(Color.White)
                                .border(1.dp, Color.Black.copy(alpha = .06f), RoundedCornerShape(22.dp)).padding(8.dp),
                                contentAlignment = Alignment.Center) {
                                val image = bitmap
                                if (image != null) Image(image.asImageBitmap(), "汽水音乐登录二维码",
                                    Modifier.fillMaxSize().testTag("qishui_login_qr"))
                                else if (busy) CircularProgressIndicator(Modifier.size(30.dp))
                                else Icon(MusicIcons.Update, null, Modifier.size(34.dp), tint = Color(0xFF747C89))
                            }
                            GlassActionButton(if (session == null) "获取二维码" else "刷新二维码", ::requestQr,
                                Modifier.testTag("qishui_login"), enabled = !busy, fillWidth = false)
                            Text("授权只用于汽水音乐账号读取与收藏，凭据保存在系统安全存储中。", fontSize = 12.sp,
                                lineHeight = 18.sp, color = COUITheme.colorScheme.labelSecondaryVariant)
                        }
                    }
                }
                val authorizationError = account.authorizationError
                if (authorizationError != null) item(key = "authorization-error") {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(COUITheme.colorScheme.error.copy(alpha = .08f)).padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(MusicIcons.Info, null, Modifier.size(18.dp), tint = COUITheme.colorScheme.error)
                        Text(authorizationError, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 20.sp,
                            color = COUITheme.colorScheme.error)
                    }
                }
                if (status.isNotBlank()) item(key = "status") {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(COUITheme.colorScheme.primary.copy(alpha = .06f)).padding(14.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }.testTag("qishui_login_status"),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp))
                        else Icon(MusicIcons.Info, null, Modifier.size(18.dp), tint = COUITheme.colorScheme.primary)
                        Text(status, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 20.sp,
                            color = COUITheme.colorScheme.labelPrimary.copy(alpha = .75f))
                    }
                }
            }
        }
    }
}
