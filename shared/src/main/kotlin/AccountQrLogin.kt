// CurrentMusicX feature/account/AccountQrLogin.kt. Desktop image and string resources.
import androidx.compose.ui.graphics.ImageBitmap
import java.util.Base64
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.data.kugou.KugouQrStatus
import io.github.currencortex.music.data.qishui.QishuiQrStatus
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import com.google.zxing.*
import com.google.zxing.qrcode.QRCodeWriter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.*

internal enum class ScanPhase { Loading, Waiting, Scanned, Confirmed, Unavailable }

internal data class LoginQr(
    val phase: ScanPhase = ScanPhase.Loading,
    val bitmap: ImageBitmap? = null,
    val message: String = "",
)

internal suspend fun decodeQrImage(value: String): ImageBitmap? = withContext(Dispatchers.Default) {
    val bytes = Base64.getMimeDecoder().decode(value.substringAfter("base64,"))
    javax.imageio.ImageIO.read(bytes.inputStream())?.let(::bitmap)
}

/** Acquisition and polling belong to the same job. Switching tabs cancels both, opening a scanner app does not. */
@Composable
internal fun <T> rememberLoginQr(
    request: Any?,
    generation: Int,
    start: suspend () -> T,
    image: suspend (T) -> ImageBitmap?,
    check: suspend (T) -> LoginQr,
    timeout: Long = 180_000L,
    pollIntervalMs: Long = 2_000L,
    retryErrors: Boolean = false,
    release: suspend (T) -> Unit = {},
    onSuccess: () -> Unit,
): LoginQr {
    val active = LocalQrActive.current
    var qr by remember(request, generation, active) { mutableStateOf(LoginQr()) }
    LaunchedEffect(request, generation, active) {
        if (!active || request == null) return@LaunchedEffect
        val result = appResult {
            val session = start()
            try {
                val bitmap = image(session) ?: return@appResult LoginQr(ScanPhase.Unavailable)
                qr = LoginQr(ScanPhase.Waiting, bitmap)
                withTimeoutOrNull(timeout) {
                    while (qr.phase == ScanPhase.Waiting || qr.phase == ScanPhase.Scanned) {
                        delay(pollIntervalMs)
                        qr = when (val poll = appResult { check(session) }) {
                            is AppResult.Success -> poll.value.copy(bitmap = bitmap)
                            is AppResult.Failure -> {
                                if (!retryErrors) return@withTimeoutOrNull LoginQr(ScanPhase.Unavailable, message = poll.message)
                                qr.copy(message = poll.message)
                            }
                        }
                    }
                    qr.copy(bitmap = null)
                } ?: LoginQr(ScanPhase.Unavailable)
            } finally {
                withContext(NonCancellable) { withTimeoutOrNull(3_000) { appResult { release(session) } } }
            }
        }
        ensureActive()
        when (result) {
            is AppResult.Failure -> qr = LoginQr(ScanPhase.Unavailable, message = result.message)
            is AppResult.Success -> {
                qr = result.value
                if (result.value.phase == ScanPhase.Confirmed) onSuccess()
            }
        }
    }
    return qr
}

@Composable
internal fun AccountQrLogin(
    scanner: String,
    qr: LoginQr,
    imageTag: String,
    statusTag: String,
    refreshTag: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = COUITheme.colorScheme
    val title = "使用 $scanner 扫码登录"
    val loading = qr.phase == ScanPhase.Loading
    val failed = qr.phase == ScanPhase.Unavailable
    val confirmed = qr.phase == ScanPhase.Confirmed
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = COUITheme.textStyles.headlineXS, textAlign = TextAlign.Center)
        // QR symbols need a white quiet zone even in dark mode.
        Box(Modifier.widthIn(max = 224.dp).fillMaxWidth().aspectRatio(1f)
            .background(if (qr.bitmap != null) Color.White else colors.labelPrimary.copy(alpha = .04f),
                RoundedCornerShape(20.dp)).padding(8.dp), contentAlignment = Alignment.Center) {
            when {
                qr.bitmap != null -> Image(qr.bitmap, title, Modifier.fillMaxSize().testTag(imageTag),
                    filterQuality = FilterQuality.None)
                loading -> CircularProgressIndicator(Modifier.size(28.dp))
                else -> Icon(if (confirmed) MusicIcons.Check else MusicIcons.Update, null,
                    Modifier.size(36.dp), tint = colors.labelSecondaryVariant)
            }
        }
        Row(Modifier.widthIn(max = 240.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val step = when (qr.phase) {
                ScanPhase.Confirmed -> 2
                ScanPhase.Scanned -> 1
                ScanPhase.Waiting -> 0
                else -> -1
            }
            listOf("扫码", "确认授权", "登录成功")
                .forEachIndexed { index, label ->
                    if (index > 0) Spacer(Modifier.weight(1f).height(2.dp)
                        .background(if (index <= step) colors.primary else colors.labelPrimary.copy(alpha = .10f), CircleShape))
                    Text(label, fontSize = 13.sp,
                        color = if (index <= step) colors.primary else colors.labelSecondaryVariant)
                }
        }
        val message = qr.message.ifBlank {
            (when (qr.phase) {
                ScanPhase.Loading -> "正在获取二维码…"
                ScanPhase.Waiting -> "等待扫码"
                ScanPhase.Scanned -> "已扫码，请在手机上确认登录"
                ScanPhase.Confirmed -> "已登录"
                ScanPhase.Unavailable -> "二维码不可用，请刷新后重试"
            })
        }
        Text(message, Modifier.testTag(statusTag).semantics { liveRegion = LiveRegionMode.Polite },
            color = if (failed) colors.error else colors.labelSecondaryVariant, fontSize = 13.sp,
            lineHeight = 19.sp, textAlign = TextAlign.Center)
        GlassActionButton("刷新二维码", onRefresh,
            Modifier.testTag(refreshTag), primary = failed, enabled = enabled && !loading && !confirmed, fillWidth = false)
    }
}

private val LocalQrActive=staticCompositionLocalOf { true }
private data class BiliQrSession(val qr: BiliAuth.QrCode, val expectedRevision: Long)
private fun qrBitmap(url:String):ImageBitmap {
    val size=512
    val image=java.awt.image.BufferedImage(size,size,java.awt.image.BufferedImage.TYPE_INT_ARGB)
    image.setRGB(0,0,size,size,qrPixels(url,size),0,size)
    return bitmap(image)
}
fun qrPixels(url: String, size: Int = 512): IntArray {
    val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size,
        mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.CHARACTER_SET to "UTF-8"))
    return IntArray(size * size) { index -> if (matrix[index % size, index / size]) -16777216 else -1 }
}


@Composable internal fun PlatformQr(clients:Platforms,platform:MusicPlatform,channel:String,generation:Int,success:()->Unit):LoginQr {
    val cancelled="已取消授权"
    val failed="扫码登录失败，请刷新二维码"
    val qrFailedText="二维码获取失败，请重试"
    val profileFailedText="账号信息读取失败，请刷新二维码重试"
    val signedInTemplate="%s 已登录"
    return when(platform) {
        MusicPlatform.QQ_MUSIC -> {
            val repository=clients.qq
                rememberLoginQr(
                    request = platform to channel,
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
                onSuccess = success,
            )
        }
        MusicPlatform.KUGOU -> {
            val repository=clients.kg
                rememberLoginQr(
                    request = platform to channel,
                generation = generation,
                start = repository::startQrLogin,
                image = { session ->
                    withContext(Dispatchers.Default) {
                        qrBitmap(session.content)
                    }
                },
                check = {
                    LoginQr(when (repository.pollQrLogin(it.key).status) {
                        KugouQrStatus.WAITING -> ScanPhase.Waiting
                        KugouQrStatus.SCANNED -> ScanPhase.Scanned
                        KugouQrStatus.CONFIRMED -> ScanPhase.Confirmed
                        KugouQrStatus.EXPIRED -> ScanPhase.Unavailable
                    })
                },
                retryErrors = true,
                onSuccess = success,
            )
        }
        MusicPlatform.QISHUI -> {
            val repository=clients.qs
                rememberLoginQr(
                    request = platform to channel,
                generation = generation,
                start = { if(channel=="mobile")repository.startMobileQrLogin() else repository.startLogin() },
                image = { decodeQrImage(it.imageUrl) },
                check = {
                    val result = if(channel=="mobile")repository.pollMobileQrLogin(it.key) else repository.pollLogin(it.key)
                    when (result.status) {
                        QishuiQrStatus.WAITING -> LoginQr(ScanPhase.Waiting)
                        QishuiQrStatus.SCANNED -> LoginQr(ScanPhase.Scanned)
                        QishuiQrStatus.CONFIRMED -> LoginQr(ScanPhase.Confirmed)
                        QishuiQrStatus.EXPIRED -> LoginQr(ScanPhase.Unavailable, message = result.message)
                        QishuiQrStatus.ERROR -> LoginQr(
                            if (result.transient) ScanPhase.Waiting else ScanPhase.Unavailable,
                            message = result.message,
                        )
                    }
                },
                timeout = 300_000L,
                retryErrors = true,
                pollIntervalMs = if(channel=="mobile")3500L else 2000L,
                release = { if(channel=="mobile")repository.cancelMobileQrLogin(it.key) else repository.cancelLogin(it.key) },
                onSuccess = success,
            )
        }
        MusicPlatform.BILIBILI -> {
            val store=clients.session
                rememberLoginQr(
                    request = platform to channel,
                generation = generation,
                start = {
                    val expected = store.revision.value
                    val generated = withContext(Dispatchers.IO) { BiliAuth.generate() }
                        ?: throw ApiException(ErrorKind.Server, userMessage = qrFailedText)
                    BiliQrSession(generated, expected)
                },
                image = { session ->
                    withContext(Dispatchers.Default) {
                        qrBitmap(session.qr.url)
                    }
                },
                check = { session ->
                    val poll = withContext(Dispatchers.IO) { BiliAuth.poll(session.qr.key) }
                    when (poll.state) {
                        BiliAuth.Poll.WAITING -> LoginQr(ScanPhase.Waiting)
                        BiliAuth.Poll.SCANNED -> LoginQr(ScanPhase.Scanned)
                        BiliAuth.Poll.EXPIRED -> LoginQr(ScanPhase.Unavailable)
                        BiliAuth.Poll.SUCCESS -> {
                            val (cookies, profile) = withContext(Dispatchers.IO) {
                                val completed = BiliAuth.completeCookies(poll.cookies)
                                completed to BiliAuth.profile(BiliAuth.cookieHeader(completed))
                            }
                            if (profile != null && store.login(session.expectedRevision, cookies, profile)) {
                                val name = profile.uname.ifBlank { platform.label }
                                LoginQr(ScanPhase.Confirmed, message = String.format(signedInTemplate, name))
                            } else {
                                LoginQr(ScanPhase.Unavailable, message = profileFailedText)
                            }
                        }
                        BiliAuth.Poll.UNKNOWN -> LoginQr(ScanPhase.Waiting, message = poll.message)
                    }
                },
                timeout = 180_000L,
                pollIntervalMs = 1_500L,
                retryErrors = true,
                onSuccess = success,
            )
        }
        else -> error("网易云使用独立登录页")
    }
}

@Composable fun PlatformAccount(d:TabletModel,platform:MusicPlatform) {
    val clients=d.platforms
    val revision by d.community.accounts.sessionRevision.collectAsState()
    key(platform,revision) {
        var generation by remember { mutableIntStateOf(0) }
        var channel by remember { mutableIntStateOf(0) }
        val account=accountLabel(d,platform)
        val qs=if(platform==MusicPlatform.QISHUI)clients.qs.state.collectAsState().value else null
        var adding by remember(qs?.loggedIn,qs?.mobileLoggedIn){mutableStateOf(false)}
        val signedIn=account!=null
        var previous by remember { mutableStateOf(signedIn) }
        LaunchedEffect(signedIn) {
            if (previous!=signedIn) {
                previous=signedIn
                d.platformLikes.keys.filter { it.first.name==platform.name }.forEach { d.platformLikes.remove(it) }
                if (platform==d.s.opt.platform) d.refresh++
            }
        }
        val scope=rememberCoroutineScope()
        Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            if(account!=null) {
                Label(platform.label+" · "+account.orEmpty().ifBlank{"已登录"})
                if(qs!=null){
                    fun tier(value:String)=when(value){"NONE"->"未显示会员";"MEMBER"->"会员";else->value}
                    if(qs.loggedIn)Label("抖音授权 · "+qs.nickname+" · "+tier(qs.membership.name))
                    if(qs.mobileLoggedIn)Label("汽水高音质 · "+qs.mobileNickname+" · "+tier(qs.mobileMembership.name))
                    if(!qs.loggedIn||!qs.mobileLoggedIn){
                        Label("请用同一会员账号授权。搜索歌曲使用抖音授权，高音质授权适用于支持的歌单和推荐。")
                        TabletButton(if(adding)"取消补充授权" else if(!qs.loggedIn)"补充抖音授权" else "补充汽水高音质授权"){adding=!adding}
                    }
                }
                TabletButton("退出登录"){scope.launch {
                    withContext(Dispatchers.IO){
                        when(platform){
                            MusicPlatform.QQ_MUSIC -> clients.qq.logout()
                            MusicPlatform.KUGOU -> clients.kg.logout()
                            MusicPlatform.QISHUI -> clients.qs.logoutAll()
                            MusicPlatform.BILIBILI -> clients.session.clear()
                            else -> Unit
                        }
                    }
                }}
            }
            if(account==null||adding) {
                val options by produceState<List<String>?>(null,platform,generation,qs?.loggedIn,qs?.mobileLoggedIn){
                    value=when(platform){
                        MusicPlatform.QQ_MUSIC -> when(val result=appResult { clients.qq.channels() }){
                            is AppResult.Success -> result.value.usableChannels.map { it.id }.filter { it!="phone" }
                            is AppResult.Failure -> emptyList()
                        }
                        MusicPlatform.QISHUI -> listOfNotNull("mobile".takeUnless{qs?.mobileLoggedIn==true},"car".takeUnless{qs?.loggedIn==true})
                        else -> listOf("default")
                    }
                }
                val ids=options
                if(ids==null) { Label("正在读取可用登录方式…");return@Column }
                if(ids.isEmpty()){ TabletButton("重新读取登录方式"){generation++};return@Column }
                val labels=ids.map{when(it){
                    "qq" -> "QQ"
                    "wechat" -> "微信"
                    "qqmusic" -> "QQ 音乐"
                    "car" -> "抖音"
                    else -> platform.label
                }}
                val selected=channel.coerceIn(ids.indices)
                if(ids.size>1) SettingsSegmentedControl(labels,selected,{channel=it},Modifier.widthIn(max=340.dp))
                val scanner=labels[selected]
                val qr=PlatformQr(clients,platform,ids[selected],generation) {}
                AccountQrLogin(scanner,qr,"account_image","account_status","account_refresh",{generation++})
            }
        }
    }
}
