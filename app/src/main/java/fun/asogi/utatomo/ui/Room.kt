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
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val foreground=lifecycle==Lifecycle.State.RESUMED
    val drawer=rememberDrawerState(DrawerValue.Closed)
    val scope=rememberCoroutineScope()
    val active=foreground && !s.drawer && s.panel==null && !s.popup && s.noteTip==null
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
                            if(p.track==null) Welcome(s)
                            else {
                                if(!short) ReadingBar(s,d)
                                if(p.lines.isEmpty()) Missing(s,p)
                                else Score(s,p,d,time,active && !reduced,short)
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
                    Panel.Editor -> Editor(s,p,d)
                    Panel.Dictionary -> DictionaryScreen(s,s.query,s::close)
                    Panel.Library -> LibraryScreen(s,p)
                    Panel.Search -> SearchScreen(s)
                    Panel.Export -> ExportScreen(s,p,d)
                    Panel.Sources,Panel.Import,Panel.Versions,Panel.Tools,Panel.Lookup,Panel.LineMenu,Panel.Lists -> {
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
                    Panel.Support -> AlertDialog(s::close,title={Text("赞赏作者")},text={
                        Column(Modifier.verticalScroll(rememberScrollState())) { Information(s,dest) }
                    },confirmButton={TextButton(s::close){Text("关闭")}})
                    else -> SettingsScreen(s,prefs,dest)
                }
            }
        }
    }
}

@Composable private fun Heading(s: Studio,p: Playback,d: Display,wide: Boolean,short: Boolean,menu: ()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=5.dp).heightIn(min=if(short)58.dp else 66.dp),verticalAlignment=Alignment.CenterVertically) {
        if(!wide) Glyph(Icons.Rounded.Menu,"打开导航",act=menu) else Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f),Arrangement.spacedBy(if(short)3.dp else 5.dp)) {
            Row(Modifier.clip(CircleShape).background(ink.wash).clickable { s.open(Panel.Sources) }
                .padding(horizontal=9.dp,vertical=3.dp),Arrangement.spacedBy(5.dp),Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(ink.accent,CircleShape))
                Label(p.label(),color=ink.accent,size=12,bold=true)
                Icon(Icons.Rounded.ExpandMore,null,Modifier.size(14.dp),ink.accent)
            }
            val track=p.track
            Label(if(track==null || p.mode==Mode.SAMPLE) "咏伴 · Utatomo" else listOf(track.title,track.artist).filter { it.isNotBlank() }.joinToString(" · "),
                Modifier.clickable { s.open(if(track==null) Panel.About else Panel.Versions) },size=14,bold=true)
        }
        if(short && p.track!=null) {
            Chip("注音",d.ruby) { s.display { copy(ruby=!ruby) } }
            if(wide) {
                Spacer(Modifier.width(8.dp))
                Chip("译文",d.translation) { s.display { copy(translation=!translation) } }
            }
            Spacer(Modifier.width(8.dp))
        }
        if(short && p.track!=null) Glyph(Icons.Rounded.Tune,"读音与排版") { s.open(Panel.Tools) }
        Glyph(Icons.AutoMirrored.Rounded.MenuBook,"离线日语字典") { s.query=""; s.open(Panel.Dictionary) }
        Glyph(Icons.Rounded.Search,"搜歌词") { s.query=p.track?.title.orEmpty(); s.open(Panel.Search) }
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

@Composable private fun ReadingBar(s: Studio,d: Display) {
    var shown by remember { mutableStateOf(true) }
    Row(Modifier.fillMaxWidth().padding(horizontal=9.dp,vertical=if(shown)6.dp else 0.dp),verticalAlignment=Alignment.CenterVertically) {
        AnimatedVisibility(shown,Modifier.weight(1f),enter=fadeIn()+expandVertically(),exit=shrinkVertically()+fadeOut()) {
            ReadingChips(s,d)
        }
        if(!shown) Label("读音与排版",Modifier.weight(1f).padding(start=10.dp).clickable { shown=true },ink.muted,14)
        Spacer(Modifier.width(8.dp))
        Glyph(Icons.Rounded.Tune,"字号、对齐与版本",Modifier.size(38.dp),ink.muted,21) { s.open(Panel.Tools) }
        Glyph(if(shown) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            if(shown)"收起读音" else "展开读音",Modifier.size(32.dp),ink.muted,20) { shown=!shown }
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
        Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(10.dp),Alignment.CenterVertically) {
            Brand(s,34)
            Label("咏伴",Modifier.weight(1f),size=21,bold=true)
            if(d.companion!="off") Mascot(motion && d.companion=="auto",Modifier.size(68.dp))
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
@Composable private fun Welcome(s: Studio) {
    Column(Modifier.fillMaxSize().navigationBarsPadding().paperScroll().padding(24.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Brand(s,76)
        Spacer(Modifier.height(18.dp))
        Text("今天，想唱哪一首？",fontSize=26.sp,fontWeight=FontWeight.Bold)
        Hint("选一首歌，跟着读音慢慢唱。",Modifier.padding(top=8.dp,bottom=30.dp))
        Box(Modifier.widthIn(max=460.dp)) {
            Block {
                Cell("跟随手机音乐","网易云音乐及其他播放器",Icons.Rounded.Headphones) { s.open(Panel.Sources) }
                HorizontalDivider(color=ink.rule)
                AudioChoice(s)
                HorizontalDivider(color=ink.rule)
                Cell("体验随包示例","日英双语 · 40 秒",Icons.Rounded.PlayCircle) { s.player.sample(true) }
            }
        }
        TextButton({s.open(Panel.Import)},Modifier.padding(top=14.dp)) { Text("只想看词？导入歌词") }
    }
}
@Composable private fun Missing(s: Studio,p: Playback) {
    Column(Modifier.fillMaxSize().paperScroll(),Arrangement.Center,Alignment.CenterHorizontally) {
        Hint(if(p.selected.isNotEmpty()) "正在排版…" else "还没有练唱谱")
        Row { TextButton({s.query=p.track?.title.orEmpty();s.open(Panel.Search)}) {Text("搜索歌词")}
            TextButton({s.open(Panel.Import)}) {Text("导入歌词")} }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable fun Brand(s: Studio,size: Int) {
    Icon(painterResource(R.drawable.ic_note),"咏伴",Modifier.size(size.dp).clip(RoundedCornerShape((size*.3).dp))
        .background(ink.accent).combinedClickable(onDoubleClick=s.activity::chime,onClick={}).padding((size*.14).dp),ink.page)
}

@Composable private fun Side(s: Studio,p: Playback,d: Display,motion: Boolean,hide: ()->Unit) {
    fun go(dest: Panel) { hide(); s.open(dest) }
    Column(Modifier.fillMaxSize().paperScroll(ink.sheet).padding(18.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Brand(s,44)
            Column { Label("咏伴",size=23,bold=true); Label("Utatomo",color=ink.muted,size=13) }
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
