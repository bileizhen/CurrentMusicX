@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class,androidx.compose.foundation.ExperimentalFoundationApi::class)
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.currencortex.music.ui.component.nativeui.*


// CurrentMusicX MusicPlatformSwitcher: reveal alternatives, then bring the selected icon home.
private val PlatformRevealEasing=CubicBezierEasing(.2f,0f,0f,1f)
private val biliMark by lazy { PathParser().parsePathString("M17.813 4.653h.854c1.51.054 2.769.578 3.773 1.574 1.004.995 1.524 2.249 1.56 3.76v7.36c-.036 1.51-.556 2.769-1.56 3.773s-2.262 1.524-3.773 1.56H5.333c-1.51-.036-2.769-.556-3.773-1.56S.036 18.858 0 17.347v-7.36c.036-1.511.556-2.765 1.56-3.76 1.004-.996 2.262-1.52 3.773-1.574h.774l-1.174-1.12a1.234 1.234 0 0 1-.373-.906c0-.356.124-.658.373-.907l.027-.027c.267-.249.573-.373.92-.373.347 0 .653.124.92.373L9.653 4.44c.071.071.134.142.187.213h4.267a.836.836 0 0 1 .16-.213l2.853-2.747c.267-.249.573-.373.92-.373.347 0 .662.151.929.4.267.249.391.551.391.907 0 .355-.124.657-.373.906zM5.333 7.24c-.746.018-1.373.276-1.88.773-.506.498-.769 1.13-.786 1.894v7.52c.017.764.28 1.395.786 1.893.507.498 1.134.756 1.88.773h13.334c.746-.017 1.373-.275 1.88-.773.506-.498.769-1.129.786-1.893v-7.52c-.017-.765-.28-1.396-.786-1.894-.507-.497-1.134-.755-1.88-.773zM8 11.107c.373 0 .684.124.933.373.25.249.383.569.4.96v1.173c-.017.391-.15.711-.4.96-.249.25-.56.374-.933.374s-.684-.125-.933-.374c-.25-.249-.383-.569-.4-.96V12.44c0-.373.129-.689.386-.947.258-.257.574-.386.947-.386zm8 0c.373 0 .684.124.933.373.25.249.383.569.4.96v1.173c-.017.391-.15.711-.4.96-.249.25-.56.374-.933.374s-.684-.125-.933-.374c-.25-.249-.383-.569-.4-.96V12.44c.017-.391.15-.711.4-.96.249-.249.56-.373.933-.373Z").toPath() }

@Composable internal fun PlatformIcon(platform:MusicPlatform,modifier:Modifier) {
    if(platform==MusicPlatform.BILIBILI) {
        Canvas(modifier) {
            drawCircle(Color(0xfffb7299))
            scale(size.width/36f,pivot=androidx.compose.ui.geometry.Offset.Zero) {
                translate(6f,6f) { drawPath(biliMark,Color.White) }
            }
        }
    } else {
        val image=remember(platform) {
            val resource="/ic_platform_"+platform.name.lowercase()+".png"
            val bytes=checkNotNull(MusicPlatform::class.java.getResourceAsStream(resource)).use { it.readBytes() }
            org.jetbrains.skia.Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }
        }
        Image(image,null,modifier.clip(CircleShape))
    }
}

@Composable private fun PlatformCell(platform:MusicPlatform,current:Boolean,enabled:Boolean,modifier:Modifier,click:()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val highlight by animateFloatAsState(if(hovered)1f else 0f,tween(125),label="Platform hover")
    val scale by animateFloatAsState(if(pressed).94f else if(hovered)1.05f else 1f,tween(125),label="Platform press")
    TooltipArea(tooltip={
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xff303034)).padding(horizontal=10.dp,vertical=6.dp)){
            Label(platform.label,13,Color.White)
        }
    },delayMillis=300,modifier=modifier) {
        Box(Modifier.fillMaxSize().clip(CircleShape)
            .background(Color.White.copy(alpha=if(current).15f else .11f*highlight))
            .semantics { contentDescription=platform.label;selected=current }
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource=interaction,indication=null,enabled=enabled,role=Role.Button,onClick=click),
            contentAlignment=Alignment.Center) {
            PlatformIcon(platform,Modifier.size(30.dp).graphicsLayer { scaleX=scale;scaleY=scale })
        }
    }
}

@Composable fun PlatformSwitcher(d:TabletModel) {
    val platform=d.s.opt.platform
    var expanded by remember(platform,d.page){mutableStateOf(false)}
    var pending by remember(platform){mutableStateOf<MusicPlatform?>(null)}
    val motion=remember(platform){Animatable(0f)}
    val alternatives=remember(platform){MusicPlatform.entries.filter{it!=platform}}
    val reduced=!LocalLiquidGlassEnabled.current || java.lang.Boolean.getBoolean("cmx.reduceMotion")
    val reveal by animateFloatAsState(if(expanded)1f else 0f,
        tween(if(reduced)0 else if(expanded)300 else 240,easing=PlatformRevealEasing),label="Platform reveal")
    LaunchedEffect(pending) {
        val target=pending ?: return@LaunchedEffect
        if(!reduced)motion.animateTo(1f,tween(280,easing=PlatformRevealEasing))
        d.switchPlatform(target)
    }
    val progress=motion.value
    val position=reveal*(1f-progress)
    val caption=(1f-position*4f).coerceAtLeast(0f)
    val ink=COUITheme.colorScheme.labelPrimary
    Box(Modifier.padding(end=8.dp).width(146.dp+84.dp*position).height(46.dp)
        .dockGlass(LocalGlassBackdrop.current,CircleShape)
        .border(1.dp,Brush.verticalGradient(listOf(Color.White.copy(.19f),Color.White.copy(.045f))),CircleShape)
        .onPreviewKeyEvent {
            if(expanded && it.key==Key.Escape && pending==null){expanded=false;true}else false
        },contentAlignment=Alignment.CenterStart) {
        if(position>0f) alternatives.forEachIndexed { index,option ->
            key(option){
                val chosen=pending==option
                PlatformCell(option,false,expanded&&position>.95f&&pending==null,
                    Modifier.offset(x=3.dp+45.dp*(index+1)*position).size(40.dp)
                        .zIndex(if(chosen)2f else 1f).graphicsLayer {
                            alpha=if(chosen)1f else position
                            scaleX=.88f+.12f*reveal
                            scaleY=scaleX
                        }){pending=option}
            }
        }
        Row(Modifier.fillMaxHeight().width(if(expanded)46.dp else 146.dp)
            .graphicsLayer {alpha=(1f-progress*1.5f).coerceAtLeast(0f)}
            .clip(CircleShape).pointerHoverIcon(PointerIcon.Hand).pointerGlow()
            .semantics {contentDescription="当前音源，"+platform.label;stateDescription=if(expanded)"已展开" else "已收起"}
            .clickable(enabled=pending==null,role=Role.Button,onClickLabel="切换音源"){expanded=!expanded}
            .padding(start=3.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(ink.copy(.13f*position)),contentAlignment=Alignment.Center) {
                PlatformIcon(platform,Modifier.size(30.dp))
            }
            if(caption>0f&&!expanded){
                Box(Modifier.weight(1f).graphicsLayer {alpha=caption},contentAlignment=Alignment.Center) {
                    Label(platform.label,13,ink)
                }
                Canvas(Modifier.padding(start=4.dp,end=13.dp).size(9.dp).graphicsLayer {alpha=caption}){
                    val path=Path().apply{moveTo(0f,size.height*.32f);lineTo(center.x,size.height*.75f);lineTo(size.width,size.height*.32f)}
                    drawPath(path,ink.copy(.72f),style=Stroke(1.6.dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
                }
            }
        }
    }
}

@Composable fun PlatformSettings(d:TabletModel) {
    val active=d.s.opt.platform
    val ink=COUITheme.colorScheme.labelPrimary
    val offset by animateFloatAsState(active.ordinal.toFloat(),tween(if(LocalLiquidGlassEnabled.current&&!java.lang.Boolean.getBoolean("cmx.reduceMotion"))240 else 0,easing=PlatformRevealEasing),label="Platform selection")
    BoxWithConstraints(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(22.dp))
        .background(ink.copy(.045f)).padding(4.dp)) {
        val slot=maxWidth/5
        Box(Modifier.offset(x=slot*offset).width(slot).height(80.dp).clip(RoundedCornerShape(18.dp))
            .background(ink.copy(.11f)).border(1.dp,ink.copy(.10f),RoundedCornerShape(18.dp)))
        Row {
            MusicPlatform.entries.forEach { platform ->
                Column(Modifier.width(slot).height(80.dp).clip(RoundedCornerShape(18.dp)).pointerGlow()
                    .pointerHoverIcon(PointerIcon.Hand).semantics {selected=active==platform}
                    .clickable(role=Role.Tab){d.switchPlatform(platform)},
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp,Alignment.CenterVertically)) {
                    PlatformIcon(platform,Modifier.size(34.dp))
                    Label(platform.label,13,if(active==platform)ink else ink.copy(.72f))
                }
            }
        }
    }
}
