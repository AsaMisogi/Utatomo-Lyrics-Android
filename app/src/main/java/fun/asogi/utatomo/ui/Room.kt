package `fun`.asogi.utatomo.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import android.os.SystemClock
import `fun`.asogi.utatomo.media.external.nowPlaying
import `fun`.asogi.utatomo.media.external.Accuracy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import android.animation.ValueAnimator
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import `fun`.asogi.utatomo.R
import `fun`.asogi.utatomo.data.storage.Display
import `fun`.asogi.utatomo.media.coordinator.*
import `fun`.asogi.utatomo.ui.score.*
import `fun`.asogi.utatomo.ui.player.*
import `fun`.asogi.utatomo.ui.library.*
import `fun`.asogi.utatomo.ui.sources.*
import `fun`.asogi.utatomo.ui.editor.Editor
import `fun`.asogi.utatomo.ui.kanji.DictionaryScreen
import `fun`.asogi.utatomo.ui.export.ExportScreen
import `fun`.asogi.utatomo.ui.settings.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun PracticeRoom(s: Studio) {
    val p by s.player.state.collectAsStateWithLifecycle()
    val prefs by s.player.preferences.collectAsStateWithLifecycle()
    val d=prefs.display
    val update by s.app.availableUpdate.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val foreground=lifecycle==Lifecycle.State.RESUMED
    val drawer=rememberDrawerState(DrawerValue.Closed)
    val scope=rememberCoroutineScope()
    val active=foreground && s.guide==null && !s.drawer && s.panel==null && !s.popup && s.noteTip==null
    val time=remember { mutableLongStateOf(s.player.position) }
    val reduced=remember(s.resume) { !ValueAnimator.areAnimatorsEnabled() }
    LaunchedEffect(p.generation) { s.a=null; s.calibrating=false; s.noteTip=null }
    LaunchedEffect(active,p.anchor,p.generation,p.accuracy) {
        if(!active) return@LaunchedEffect
        time.longValue=s.player.position
        if(p.playing) while(isActive) withFrameNanos { time.longValue=s.player.position }
    }
    val dest=s.panel
    val linked=dest in setOf(Panel.Editor,Panel.Lookup,Panel.LineMenu)
    LaunchedEffect(p.generation,p.selected,dest) {
        if(linked && !s.valid()) { s.close(); s.notice("歌曲或版本已切换") }
    }
    Paper(d.theme) {
        BoxWithConstraints {
            val wide=maxWidth>=840.dp
            val short=maxHeight<510.dp
            val open=!wide && (drawer.targetValue==DrawerValue.Open || drawer.isOpen)
            LaunchedEffect(wide) { if(wide && drawer.isOpen) drawer.snapTo(DrawerValue.Closed) }
            SideEffect { s.drawer=open }
            val slide: ()->Unit={ scope.launch { drawer.close() } }
            BackHandler(open) { slide() }
            BackHandler(dest==null && s.expanded && !open) { s.expanded=false }
            val room: @Composable ()->Unit={
                val semantics=if(dest==null)Modifier else Modifier.clearAndSetSemantics {}
                val left=WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Start)
                val sides=if(wide) WindowInsetsSides.End else WindowInsetsSides.Horizontal
                Column(semantics.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(sides+WindowInsetsSides.Top))) {
                    Row(Modifier.weight(1f)) {
                        if(wide) Box(Modifier.fillMaxHeight().background(ink.sheet).windowInsetsPadding(left)
                            .width(if(short)210.dp else 246.dp).then(if(p.track==null)Modifier.navigationBarsPadding() else Modifier)) {
                            if(short) Rail(s,d,active && !reduced)
                            else Side(s,p,d,active && !reduced) {}
                        }
                        Column(Modifier.weight(1f)) {
                            Heading(s,p,d,wide,short) { scope.launch { drawer.open() } }
                            update?.let { offer ->
                                Row(Modifier.fillMaxWidth().background(ink.wash).padding(start=14.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Label("新版本 "+offer.release.name,Modifier.weight(1f),ink.accent,14,true)
                                    TextButton({s.open(Panel.About)}) { Text("查看更新") }
                                    Glyph(Icons.Rounded.Close,"暂不提醒",act=s.app::dismissUpdate)
                                }
                            }
                            if(p.track==null) Welcome(s,p)
                            else if(p.lines.isEmpty()) Missing(s,p)
                            else {
                                if(!short) ReadingBar(s,p,d)
                                Score(s,p,d,time,active && !reduced,short)
                            }
                        }
                    }
                    if(p.track!=null) Dock(s,p,d,time,wide,short,active && !reduced)
                }
            }
            if(wide) room() else ModalNavigationDrawer(drawerState=drawer,gesturesEnabled=dest==null,drawerContent={
                ModalDrawerSheet(drawerContainerColor=ink.sheet,modifier=Modifier.width(318.dp)) {
                    Side(s,p,d,open && foreground && !reduced,slide)
                }
            },content=room)
            if(dest!=null && (!linked || s.valid())) key(dest) {
                BackHandler { s.close() }
                when(dest) {
                    Panel.Editor -> Editor(s,p)
                    Panel.Dictionary -> DictionaryScreen(s,s.query,s::close)
                    Panel.Library -> LibraryScreen(s,p)
                    Panel.Search -> SearchScreen(s)
                    Panel.Export -> ExportScreen(s,p,d)
                    Panel.Local,Panel.Sources,Panel.Import,Panel.Versions,Panel.Tools,Panel.Lookup,Panel.LineMenu,Panel.Lists -> {
                        ModalBottomSheet(s::close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
                            containerColor=ink.page,dragHandle={ BottomSheetDefaults.DragHandle(color=ink.rule) }) {
                            Column(Modifier.fillMaxWidth().paperScroll()
                                .padding(start=21.dp,end=21.dp,bottom=26.dp),Arrangement.spacedBy(10.dp)) {
                                when(dest) {
                                    Panel.Lookup,Panel.LineMenu -> ContextSheet(s,p,d,dest)
                                    Panel.Lists -> ListPicker(s,requireNotNull(s.target),s::close)
                                    else -> Sources(s,p,d,dest)
                                }
                            }
                        }
                    }
                    Panel.Paste -> PasteDialog(s)
                    Panel.Support,Panel.Channel -> AlertDialog(
                        { if(dest==Panel.Channel) s.open(Panel.About) else s.close() },
                        title={Text(if(dest==Panel.Channel)"QQ 频道" else "赞赏作者")},text={
                        Column(Modifier.verticalScroll(rememberScrollState())) { Information(s,dest) }
                    },confirmButton={TextButton({if(dest==Panel.Channel)s.open(Panel.About) else s.close()}){Text("关闭")}})
                    else -> SettingsScreen(s,prefs,dest)
                }
            }
            s.guide?.let { AccessGuide(s,it,p.connections,foreground) }
        }
    }
}

@Composable private fun Heading(s: Studio,p: Playback,d: Display,wide: Boolean,short: Boolean,menu: ()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=5.dp).heightIn(min=if(short)58.dp else 66.dp),verticalAlignment=Alignment.CenterVertically) {
        if(!wide) {
            Glyph(Icons.Rounded.Menu,"打开导航",act=menu)
            Brand(s,36)
            Spacer(Modifier.width(9.dp))
        } else Spacer(Modifier.width(14.dp))
        val home=p.track==null
        if(home || p.mode==Mode.SAMPLE) {
            Column(Modifier.weight(1f)) {
                if(!wide) Label(stringResource(R.string.app_name),
                    Modifier.clickable { s.open(if(home) Panel.About else Panel.Sources) },size=19,bold=true)
                if(!home && short) Row(Modifier.clickable { s.activity.followMusic() }.heightIn(min=if(wide)44.dp else 20.dp),
                    Arrangement.spacedBy(7.dp),Alignment.CenterVertically) {
                    if(wide) Icon(Icons.Rounded.Sync,null,Modifier.size(18.dp),ink.accent)
                    Text("体验示例 · 点此切换同步手机音乐",color=ink.accent,fontSize=if(wide)15.sp else 13.sp,lineHeight=18.sp)
                }
            }
        } else {
            Column(Modifier.weight(1f)) {
                val (dot,status)=when {
                    !p.connected -> ink.muted to "未连接"
                    p.accuracy==Accuracy.SYNCED -> ink.accent to "同步中"
                    p.accuracy==Accuracy.ESTIMATED -> Color(0xffe7a33e) to "估算进度"
                    else -> ink.muted to "无进度"
                }
                Row(Modifier.clickable { s.open(Panel.Sources) }.semantics { stateDescription=status }
                    .heightIn(min=24.dp),Arrangement.spacedBy(4.dp),Alignment.CenterVertically) {
                    Spacer(Modifier.size(7.dp).background(dot,CircleShape))
                    Label(p.label(),Modifier.weight(1f,fill=false),color=ink.accent,size=13,bold=true)
                    Icon(Icons.Rounded.ExpandMore,null,Modifier.size(16.dp),ink.accent)
                }
                Text(p.track.title.ifBlank { "未知曲目" },Modifier.clickable { s.open(Panel.Versions) },
                    color=ink.text,fontSize=15.sp,fontWeight=FontWeight.SemiBold,lineHeight=19.sp,
                    maxLines=if(short) 1 else 2,overflow=TextOverflow.Ellipsis)
            }
        }
        if(home) {
            Glyph(Icons.AutoMirrored.Rounded.MenuBook,"离线字典") { s.query=""; s.open(Panel.Dictionary) }
            Glyph(Icons.Rounded.Settings,"设置") { s.open(Panel.Settings) }
            return@Row
        }
        if(short && p.lines.isNotEmpty()) {
            Chip("注音",d.ruby) { s.display { copy(ruby=!ruby) } }
            if(wide) {
                Spacer(Modifier.width(8.dp))
                Chip("译文",d.translation) { s.display { copy(translation=!translation) } }
            }
            Spacer(Modifier.width(8.dp))
            Glyph(Icons.Rounded.Tune,"读音与排版") { s.open(Panel.Tools) }
        }
        Glyph(Icons.AutoMirrored.Rounded.MenuBook,"离线日语字典") { s.query=""; s.open(Panel.Dictionary) }
        Glyph(Icons.Rounded.Search,"搜歌词") { s.query=p.track.title; s.open(Panel.Search) }
        Box {
            Glyph(Icons.Rounded.MoreVert,"更多") { s.popup=true }
            DropdownMenu(s.popup,{s.popup=false}) {
                fun choose(dest: Panel) { s.popup=false;s.open(dest) }
                listOf(Triple("导入歌词",Icons.Rounded.FileOpen,Panel.Import),
                    Triple("导出练唱谱",Icons.Rounded.IosShare,Panel.Export),
                    Triple("设置",Icons.Rounded.Settings,Panel.Settings)).forEach { (label,icon,dest)->
                    DropdownMenuItem({ Text(label) },{ choose(dest) },leadingIcon={ Icon(icon,null) },
                        enabled=dest!=Panel.Export || p.lines.isNotEmpty())
                }
            }
        }
    }
}

@Composable private fun ReadingBar(s: Studio,p: Playback,d: Display) {
    Row(Modifier.fillMaxWidth().padding(start=16.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically) {
        if(p.mode==Mode.SAMPLE) {
            Row(Modifier.weight(1f).clickable { s.activity.followMusic() }.heightIn(min=44.dp),
                Arrangement.spacedBy(7.dp),Alignment.CenterVertically) {
                Icon(Icons.Rounded.Sync,null,Modifier.size(18.dp),ink.accent)
                Text("体验示例 · 点此切换同步手机音乐",color=ink.accent,fontSize=14.sp,lineHeight=19.sp)
            }
        } else {
            Box(Modifier.weight(1f)) {
                Strip {
                    Chip("注音",d.ruby) { s.display { copy(ruby=!ruby) } }
                    Chip("译文",d.translation) { s.display { copy(translation=!translation) } }
                    Chip("查词",d.dict) { s.display { copy(dict=!dict) } }
                }
            }
        }
        Glyph(Icons.Rounded.Tune,"读音、排版与歌词偏移",tint=ink.muted,size=22) { s.open(Panel.Tools) }
    }
}
@Composable fun ReadingChips(s: Studio,d: Display) {
    Strip(gap=8.dp,end=12.dp) {
        Chip("注音",d.ruby,pad=11.dp) { s.display { copy(ruby=!ruby) } }
        Chip("译文",d.translation,pad=11.dp) { s.display { copy(translation=!translation) } }
        Chip("罗马音",d.romaji,pad=11.dp) { s.display { copy(romaji=!romaji) } }
        Chip("粤拼",d.cantonese,pad=11.dp) { s.display { copy(cantonese=!cantonese) } }
        Chip("查词",d.dict,pad=11.dp) { s.display { copy(dict=!dict) }; if(!d.dict)s.notice("点一个词查看释义与修正") }
    }
}
@Composable private fun Rail(s: Studio,d: Display,motion: Boolean) {
    Column(Modifier.fillMaxSize().paperScroll(ink.sheet,36.dp).padding(start=18.dp,end=12.dp,top=5.dp,bottom=20.dp)) {
        Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(6.dp),Alignment.CenterVertically) {
            Brand(s,34)
            Label(stringResource(R.string.app_name),Modifier.weight(1f),size=19,bold=true)
            if(d.companion!="off") Mascot(motion && d.companion=="auto",Modifier.size(48.dp))
        }
        @Composable fun link(name: String,icon: androidx.compose.ui.graphics.vector.ImageVector,dest: Panel,recent: Boolean=false) {
            Row(Modifier.fillMaxWidth().clickable { s.recent=recent;s.open(dest) }.height(44.dp),
                Arrangement.spacedBy(14.dp),Alignment.CenterVertically) {
                Icon(icon,null,Modifier.size(21.dp),ink.accent)
                Label(name)
            }
        }
        link("来源与连接",Icons.Rounded.GraphicEq,Panel.Sources)
        link("最近播放",Icons.Rounded.History,Panel.Library,true)
        link("曲库收藏",Icons.Rounded.LibraryMusic,Panel.Library)
        link("播放信息",Icons.Rounded.Info,Panel.Versions)
        HorizontalDivider(Modifier.padding(vertical=7.dp),color=ink.rule)
        link("设置",Icons.Rounded.Settings,Panel.Settings)
        link("使用指南",Icons.Rounded.AutoStories,Panel.Guide)
        link("赞赏作者",Icons.Rounded.CardGiftcard,Panel.Support)
        TextButton({s.open(Panel.About)}) { Text("由 朝禊ASOGI 制作") }
    }
}
@Composable private fun Welcome(s: Studio,p: Playback) {
    val listener=listenerAccess(s)
    val playing=if(listener) nowPlaying(p.connections.sources,SystemClock.elapsedRealtime()) else null
    val button=ink.accent
    val onButton=ink.page
    Column(Modifier.fillMaxSize().navigationBarsPadding().paperScroll().padding(horizontal=20.dp,vertical=24.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Column(Modifier.widthIn(max=520.dp).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Text("今天，想唱哪一首？",Modifier.padding(start=3.dp,bottom=8.dp),
                fontSize=28.sp,lineHeight=36.sp,fontWeight=FontWeight.Bold)
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(button,button.mix(ink.text,.23f))))
                .clickable { s.activity.followMusic() }) {
                Canvas(Modifier.align(Alignment.TopEnd).padding(top=16.dp,end=20.dp).size(146.dp,64.dp)) {
                    val bars=listOf(4,9,14,8,21,31,18,10,17,26,14,6,11,20,14,7,10)
                    bars.forEachIndexed { i,h ->
                        val x=(i+1)*size.width/bars.size
                        drawLine(onButton.copy(alpha=.14f),Offset(x,center.y-h.dp.toPx()),
                            Offset(x,center.y+h.dp.toPx()),4.dp.toPx(),StrokeCap.Round)
                    }
                }
                Column(Modifier.padding(21.dp),Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Headphones,null,Modifier.size(38.dp),onButton)
                    if(playing==null) {
                        Text("跟随手机音乐跟唱",color=onButton,fontSize=23.sp,lineHeight=31.sp,fontWeight=FontWeight.Bold)
                        Text("自动识别网易云、QQ音乐、酷狗、Apple Music 等",
                            color=onButton,fontSize=14.sp,lineHeight=21.sp)
                    } else {
                        Label(playing.appName+" · 正在播放",color=onButton.copy(alpha=.82f),size=14)
                        Label(playing.meta.title,color=onButton,size=26,bold=true)
                        if(playing.meta.artist.isNotBlank()) Label(playing.meta.artist,color=onButton,size=15)
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.clip(CircleShape).background(onButton).padding(horizontal=16.dp,vertical=10.dp),
                        Arrangement.spacedBy(8.dp),Alignment.CenterVertically) {
                        Label(when { !listener->"1 步开启同步"; playing!=null->"开始跟唱"; else->"连接播放器" },
                            color=button,size=15,bold=true)
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward,null,Modifier.size(18.dp),button)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),Arrangement.spacedBy(12.dp)) {
                @Composable fun choice(icon: ImageVector,title: String,detail: String,action: ()->Unit) {
                    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(21.dp))
                        .background(ink.sheet).clickable(onClick=action).padding(horizontal=15.dp,vertical=18.dp),
                        Arrangement.spacedBy(5.dp)) {
                        Icon(icon,null,Modifier.padding(bottom=7.dp).size(28.dp),ink.accent)
                        Text(title,fontSize=16.sp,lineHeight=22.sp,fontWeight=FontWeight.SemiBold)
                        Hint(detail)
                    }
                }
                choice(Icons.Rounded.FolderOpen,"打开本地歌曲","选音乐或目录") { s.open(Panel.Local) }
                choice(Icons.Rounded.PlayCircle,"先试唱 40 秒示例","无需权限") { s.player.sample(true) }
            }
            TextButton({s.open(Panel.Import)},Modifier.align(Alignment.CenterHorizontally)) {
                Text("已有歌词文本？粘贴或导入歌词",color=ink.muted,fontSize=15.sp)
            }
        }
    }
}
@Composable private fun Missing(s: Studio,p: Playback) {
    Column(Modifier.fillMaxSize().paperScroll(),Arrangement.Center,Alignment.CenterHorizontally) {
        Hint(when { p.automaticMiss->"未找到确切的歌词匹配"; p.selected.isNotEmpty()->"正在排版…"; else->"还没有练唱谱" })
        Row(Modifier.padding(top=12.dp),Arrangement.spacedBy(10.dp),Alignment.CenterVertically) {
            FilledTonalButton({s.query=p.track?.title.orEmpty();s.open(Panel.Search)}) { Text("手动搜索歌词") }
            TextButton({s.open(Panel.Import)}) { Text("导入歌词") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable fun Brand(s: Studio,size: Int) {
    Image(painterResource(R.drawable.brand),stringResource(R.string.app_name),Modifier.size(size.dp)
        .combinedClickable(onDoubleClick=s.activity::chime,onClick={}))
}

@Composable private fun Side(s: Studio,p: Playback,d: Display,motion: Boolean,hide: ()->Unit) {
    fun go(dest: Panel) { hide(); s.open(dest) }
    Column(Modifier.fillMaxSize().paperScroll(ink.sheet).padding(18.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Brand(s,44)
            Column { Label(stringResource(R.string.app_name),size=23,bold=true); Label("歌词跟唱",color=ink.muted,size=13) }
        }
        if(d.companion!="off") Mascot(motion && d.companion=="auto",Modifier.align(Alignment.CenterHorizontally).size(162.dp))
        Spacer(Modifier.height(10.dp))
        Cell("来源与连接",p.label(),Icons.Rounded.GraphicEq) { go(Panel.Sources) }
        Cell("最近播放",icon=Icons.Rounded.History) { s.recent=true;go(Panel.Library) }
        Cell("曲库收藏",icon=Icons.Rounded.LibraryMusic) { s.recent=false;go(Panel.Library) }
        Cell("播放信息",icon=Icons.Rounded.Info) { go(Panel.Versions) }
        HorizontalDivider(Modifier.padding(vertical=12.dp),color=ink.rule)
        Cell("设置",icon=Icons.Rounded.Settings) { go(Panel.Settings) }
        Cell("使用指南",icon=Icons.Rounded.AutoStories) { go(Panel.Guide) }
        Cell("赞赏作者",icon=Icons.Rounded.CardGiftcard) { go(Panel.Support) }
        Spacer(Modifier.weight(1f))
        TextButton({go(Panel.About)}) { Text("由 朝禊ASOGI 制作") }
    }
}

@Composable private fun Mascot(animate: Boolean,modifier: Modifier) {
    val c=LocalContext.current
    val drawable by produceState<Drawable?>(null,animate) {
        value=withContext(Dispatchers.IO) {
            if(Build.VERSION.SDK_INT>=28) ImageDecoder.decodeDrawable(ImageDecoder.createSource(c.assets,
                if(animate) "asako.webp" else "asako-still.webp"))
            else android.graphics.drawable.BitmapDrawable(c.resources,c.assets.open("asako-still.webp").use { BitmapFactory.decodeStream(it) })
        }
    }
    AndroidView({ ImageView(it) },modifier,update={ it.setImageDrawable(drawable) })
    DisposableEffect(drawable,animate) {
        if(Build.VERSION.SDK_INT>=28) {
            val moving=drawable as? AnimatedImageDrawable
            if(animate) moving?.apply { repeatCount=AnimatedImageDrawable.REPEAT_INFINITE;start() }
            onDispose { moving?.stop() }
        } else onDispose {}
    }
}
