import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import io.github.currencortex.music.core.config.*
import io.github.currencortex.music.feature.about.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.basic.Text

@Composable fun Credits(d:TabletModel){
 val colors=COUITheme.colorScheme
 var selected by remember{mutableStateOf<AboutCredit?>(null)}
 val onOpenMember:(AboutMember,String)->Unit={m,g->selected=AboutCredit(m,g)}
 Label("主要贡献者   "+AboutCredits.all.size,19,white,bold)
                SettingsGroup(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        ContributorWall(AboutCredits.all,
                            onSelect = { credit -> onOpenMember(credit.member, credit.group) },
                            modifier = Modifier.testTag("about_contributor_wall"))
                        Text("拖动浏览 · 点击头像查看详情",
                            Modifier.padding(horizontal = 4.dp), fontSize = 12.sp, lineHeight = 18.sp,
                            color = colors.labelSecondaryVariant)
                    }
                }
            SettingsGroup(Modifier.fillMaxWidth()) {
                ContributorNameWordmark(AboutCredits.all.map { it.member.name },
                    Modifier.padding(18.dp).testTag("about_contributor_wordmark"))
 }
 selected?.let{credit->
  val member=credit.member
  androidx.compose.ui.window.Dialog(onDismissRequest={selected=null}){
   SettingsGroup(Modifier.width(420.dp)){
    Column(Modifier.padding(24.dp).fillMaxWidth().edgeScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
     QqAvatar(member.qq,76.dp,640)
     Label(member.name,21,white,bold)
     Label(credit.group)
     Text(member.role,color=white)
     member.detail?.let{Text(it,color=secondary)}
     Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
      member.githubUrl?.let{url->TabletButton("GitHub"){d.openExternal(url)}}
      TabletButton("关闭"){selected=null}
     }
    }
   }
  }
 }
}
