// CurrentMusicX feature/account/AccountSmsForm.kt, NetEase-only desktop adaptation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.TextField
import kotlinx.coroutines.*

@Composable internal fun AccountSmsForm(
    phone: String,
    onPhoneChange: (String) -> Unit,
    code: String,
    onCodeChange: (String) -> Unit,
    cooldownUntil: Long,
    busy: Boolean,
    canSend: Boolean,
    canSubmit: Boolean,
    onSend: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    country: String? = null,
    onCountryChange: (String) -> Unit = {},
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    val focus = LocalFocusManager.current
    val submitEnabled = canSubmit && !busy
    fun submit() {
        if (!submitEnabled) return
        focus.clearFocus()
        onSubmit()
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val compact = maxWidth < 280.dp * scale
        val countryWidth = minOf(72.dp * scale, maxWidth * .32f)
        val sendWidth = minOf((if (compact) 88.dp else 128.dp) * scale, maxWidth * .46f)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (country != null) {
                    TextField(
                        country, onCountryChange, modifier = Modifier.width(countryWidth).testTag("netease_countryTag"),
                        label = "区号", singleLine = true, enabled = !busy, textStyle = io.github.suqi8.coui.kmp.theme.COUITheme.textStyles.bodyXL.copy(color=white),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                    )
                }
                TextField(
                    phone, onPhoneChange, modifier = Modifier.weight(1f).testTag("netease_phoneTag"),
                    label = "手机号", singleLine = true, enabled = !busy, textStyle = io.github.suqi8.coui.kmp.theme.COUITheme.textStyles.bodyXL.copy(color=white),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    code, onCodeChange, modifier = Modifier.weight(1f).testTag("netease_codeTag"),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), label = "验证码", singleLine = true, enabled = !busy, textStyle = io.github.suqi8.coui.kmp.theme.COUITheme.textStyles.bodyXL.copy(color=white),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                SmsSendButton(cooldownUntil, canSend && !busy, compact, onSend,
                    Modifier.width(sendWidth).testTag("netease_sendTag"))
            }
            extra()
            GlassActionButton(
                "登录网易云音乐", ::submit, Modifier.fillMaxWidth().testTag("netease_submitTag"),
                primary = true, enabled = submitEnabled,
            )
        }
    }
}
private fun clockMs()=System.nanoTime()/1000000L
@Composable private fun SmsSendButton(cooldownUntil:Long,enabled:Boolean,compact:Boolean,onSend:()->Unit,modifier:Modifier){
 var remaining by remember(cooldownUntil){mutableLongStateOf(cooldownUntil-clockMs())}
 LaunchedEffect(cooldownUntil){
  while(remaining>0){delay((remaining-1)%1000+1);remaining=cooldownUntil-clockMs()}
 }
 val label=if(remaining>0)"${(remaining+999)/1000} 秒" else if(compact)"发送" else "获取验证码"
 GlassActionButton(label,onSend,modifier,enabled=enabled&&remaining<=0)
}
@Composable fun SmsPage(d:TabletModel,scan:()->Unit){
 var country by remember{mutableStateOf("86")}
 var phone by remember{mutableStateOf("")}
 var code by remember{mutableStateOf("")}
 var busy by remember{mutableStateOf(false)}
 var approved by remember{mutableStateOf(false)}
 var message by remember{mutableStateOf("")}
 val scope=rememberCoroutineScope()
 val projectOwner=remember{d.community.session()}
 val client=remember(phone,country){NetEase()}
 fun request(send:Boolean){
  if(busy||send&&clockMs()<d.smsUntil)return
  busy=true
  if(send)d.smsUntil=clockMs()+60000
  message=if(send)"正在请求验证码" else "正在登录"
  scope.launch{
   try{
    if(send){
     withContext(Dispatchers.IO){client.sendSms(phone,country)}
     message="请查看手机短信"
    }else{
     if(!approved){
      withContext(Dispatchers.IO){client.loginSms(phone,country,code)}
      approved=true;code=""
     }
     val user=readApprovedAccount(client::account)
     ensureActive()
     if(d.page.kind in setOf("网易云登录",THIRD_PARTY)){
      d.acceptMusic(user,client,projectOwner)
     }
    }
   }catch(e:CancellationException){throw e}
   catch(e:Exception){
    message=when(e){
     is MusicFailure->loginMessage(e.status)
     is java.io.IOException->if(send)"网络异常，请先查看是否已收到短信" else "网络异常，请稍后重试"
     else->"网易云暂时无法完成登录"
    }
   }finally{busy=false}
  }
 }
 Box(Modifier.fillMaxWidth().padding(top=60.dp),contentAlignment=Alignment.TopCenter){
  Column(Modifier.widthIn(max=460.dp).fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(16.dp)){
   Label("短信登录",22,white,bold)
   Label("手机号和验证码仅提交给网易云音乐",13,secondary)
   if(!approved)AccountSmsForm(phone,{phone=it.filter{c->c in '0'..'9'}.take(15);code="";message=""},
    code,{code=it.filter{c->c in '0'..'9'}.take(8)},d.smsUntil,busy,validMobile(phone,country),
    validMobile(phone,country)&&code.length>=4,{request(true)},{request(false)},country=country,
    onCountryChange={country=it.filter{c->c in '0'..'9'}.take(4);code="";message=""})
   else GlassActionButton("重新读取账号",{request(false)},enabled=!busy)
   if(message.isNotBlank())androidx.compose.material.Text(message,color=white)
   GlassActionButton("切换到扫码登录",scan,enabled=!busy,fillWidth=false)
  }
 }
}
