// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.bilibili

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.feature.account.AccountPage
import io.github.currencortex.music.feature.binding.qrPixels
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.currencortex.music.ui.component.nativeui.SettingsDivider
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsPreference
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun BilibiliAccountScreen(container: AppContainer, page: AccountPage) {
    val store = container.biliSession
    val revision by store.revision.collectAsState()
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var qr by remember { mutableStateOf<BiliAuth.QrCode?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }

    fun requestQr() {
        if (busy) return
        busy = true
        status = "正在获取二维码…"
    }

    LaunchedEffect(Unit) {
        if (!store.loggedIn) requestQr()
    }

    LaunchedEffect(refresh, busy) {
        if (!busy) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) { BiliAuth.generate() }
        qr = result
        bitmap = result?.let { value ->
            withContext(Dispatchers.Default) {
                Bitmap.createBitmap(qrPixels(value.url), 512, 512, Bitmap.Config.ARGB_8888)
            }
        }
        status = if (result == null) "二维码获取失败，请重试" else "等待扫码"
        busy = false
    }

    LaunchedEffect(qr?.key) {
        val current = qr ?: return@LaunchedEffect
        val loginRevision = store.revision.value
        while (true) {
            delay(1_500)
            val result = withContext(Dispatchers.IO) { BiliAuth.poll(current.key) }
            if (qr?.key != current.key || store.revision.value != loginRevision) return@LaunchedEffect
            when (result.state) {
                BiliAuth.Poll.WAITING -> status = "等待扫码"
                BiliAuth.Poll.SCANNED -> status = "已扫码，请在哔哩哔哩中确认"
                BiliAuth.Poll.EXPIRED -> {
                    qr = null
                    bitmap = null
                    status = "二维码已过期，请刷新"
                    return@LaunchedEffect
                }
                BiliAuth.Poll.SUCCESS -> {
                    status = "登录成功，正在读取账号…"
                    val (cookies, profile) = withContext(Dispatchers.IO) {
                        val cookies = BiliAuth.completeCookies(result.cookies)
                        cookies to BiliAuth.profile(BiliAuth.cookieHeader(cookies))
                    }
                    if (qr?.key != current.key || store.revision.value != loginRevision) return@LaunchedEffect
                    status = if (profile != null && store.login(loginRevision, cookies, profile)) {
                        "已连接 ${profile.uname} · Lv${profile.level}"
                    } else "账号信息读取失败，请重新扫码"
                    qr = null
                    bitmap = null
                    return@LaunchedEffect
                }
                BiliAuth.Poll.UNKNOWN -> status = result.message.ifBlank { "登录状态暂时无法确认" }
            }
        }
    }

    val account = remember(store, revision) { store.profile }
    page.Content("bilibili_account_page", busy) {
        item {
            SettingsGroup {
                SettingsPreference(if (account == null) "未登录" else account.uname.ifBlank { "哔哩哔哩用户" },
                    if (account == null) "登录后读取视频字幕，并使用需要账号权限的音频地址"
                    else "Lv${account.level} · 登录凭据保存在本机的系统密钥库中")
                if (account != null) {
                    SettingsDivider()
                    SettingsPreference("刷新账号状态", "重新检查当前登录凭据", onClick = {
                        checking?.cancel()
                        val expected = store.revision.value
                        val header = store.cookieHeader()
                        status = "正在检查登录状态…"
                        checking = scope.launch {
                            val profile = withContext(Dispatchers.IO) { BiliAuth.profile(header) }
                            if (store.revision.value != expected) return@launch
                            status = if (profile != null && store.refreshProfile(expected, profile)) {
                                "登录有效 · ${profile.uname}"
                            } else "账号验证失败，请重试或重新扫码"
                        }
                    })
                    SettingsDivider()
                    SettingsPreference("退出哔哩哔哩", "移除本机保存的登录凭据", onClick = {
                        checking?.cancel()
                        store.clear()
                        qr = null
                        bitmap = null
                        status = "已退出登录"
                    })
                }
            }
        }
        if (account == null) item {
            SettingsGroup {
                Column(Modifier.fillMaxWidth().padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("用哔哩哔哩扫一扫", fontSize = 18.sp)
                    Box(Modifier.size(220.dp).clip(RoundedCornerShape(20.dp)).testTag("bilibili_login_qr"),
                        contentAlignment = Alignment.Center) {
                        bitmap?.let { Image(it.asImageBitmap(), "哔哩哔哩登录二维码", Modifier.fillMaxSize().padding(8.dp)) }
                            ?: Text(if (busy) "加载中…" else "点击获取二维码", fontSize = 13.sp,
                                color = COUITheme.colorScheme.labelSecondaryVariant)
                    }
                    GlassActionButton(if (qr == null) "获取二维码" else "刷新二维码", {
                        qr = null
                        bitmap = null
                        refresh++
                        requestQr()
                    }, modifier = Modifier.testTag("bilibili_login_refresh"), enabled = !busy)
                    Text(status.ifBlank { "登录仅用于哔哩哔哩播放、字幕与评论功能" },
                        Modifier.testTag("bilibili_login_status"), fontSize = 12.sp,
                        color = COUITheme.colorScheme.labelSecondaryVariant)
                }
            }
        }
        if (account != null && status.isNotBlank()) item {
            Text(status, Modifier.fillMaxWidth().testTag("bilibili_account_status"),
                fontSize = 12.sp, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
    }
}
