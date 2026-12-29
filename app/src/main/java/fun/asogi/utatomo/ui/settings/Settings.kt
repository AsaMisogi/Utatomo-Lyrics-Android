package `fun`.asogi.utatomo.ui.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import `fun`.asogi.utatomo.ui.*
import kotlinx.coroutines.*
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.ui.viewinterop.AndroidView
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.overlay.OverlayLyricView
import `fun`.asogi.utatomo.ui.player.*
import `fun`.asogi.utatomo.ui.score.ScoreLyricCanvas
import `fun`.asogi.utatomo.ui.sources.SizeAlign
import kotlin.math.roundToInt

private val titles=mapOf(Panel.Settings to "设置", Panel.Reading to "阅读与播放",Panel.Colors to "主题配色",
    Panel.Overlay to "悬浮歌词",Panel.Backup to "备份与数据",Panel.About to "连接、更新与关于",
    Panel.Guide to "使用指南",Panel.Support to "赞赏作者",Panel.Channel to "QQ 频道",Panel.Licenses to "开源许可")
@Composable fun SettingsScreen(s: Studio,p: Preferences,dest: Panel) {
    val d=p.display
    val parent=when(dest) {
        Panel.Reading,Panel.Colors,Panel.Overlay,Panel.Backup,Panel.About -> Panel.Settings
        Panel.Channel,Panel.Licenses -> Panel.About
        else -> null
    }
    fun back() { if(parent==null)s.close() else s.open(parent) }
    BackHandler(onBack=::back)
    Screen(titles.getValue(dest),::back) {
        Scroll {
            when(dest) {
                Panel.Settings -> {
                    Preview(s,d)
                    listOf(Triple(Panel.Reading,Icons.Rounded.TextFields,"跟随、时间偏移、字体与笔记"),
                        Triple(Panel.Colors,Icons.Rounded.Palette,"配色、明暗与 Asako"),
                        Triple(Panel.Overlay,Icons.Rounded.PictureInPictureAlt,"内容、穿透锁定与样式"),
                        Triple(Panel.Backup,Icons.Rounded.Inventory2,"导出、恢复与缓存管理"),
                        Triple(Panel.About,Icons.Rounded.Info,"权限、版本、诊断与作者")).forEach { (key,icon,sub)->
                        Cell(titles.getValue(key),sub,icon) { s.open(key) }
                    }
                }
                Panel.Colors -> Colors(s,d)
                Panel.Reading -> Reading(s,d)
                Panel.Overlay -> Floating(s,p.overlay)
                Panel.Backup -> Backup(s)
                Panel.About -> About(s,p)
                else -> Information(s,dest)
            }
        }
    }
}
internal const val previewMs=2222L // 已唱到「を」，下一字「追」及其假名均未开始
internal val example=Line("朝の光を追いかけて",0,5000,translation="追逐清晨的阳光",tokens=listOf(
    Token("朝","あさ","ja",romaji="asa"),Token("の",language="ja",romaji="no"),
    Token("光","ひかり","ja",romaji="hikari"),Token("を",language="ja",romaji="o"),
    Token("追いかけて",language="ja",romaji="oikakete",rubyParts=listOf(Ruby("追","お"),Ruby("いかけて","")))
))
@Composable private fun Preview(s: Studio,d: Display) {
    val font by produceState<Typeface?>(null,d.lyricFont) { value=s.app.settings.font(d.lyricFont) }
    val position=remember(d.lyricOffset) { mutableLongStateOf(previewMs+d.lyricOffset) }
    Block {
        Spacer(Modifier.height(5.dp))
        ScoreLyricCanvas(example,d,true,position,5000,font,null,{}, {})
        if(d.translation) Hint(example.translation,Modifier.align(when(d.align){
            "left"->Alignment.Start;"right"->Alignment.End;else->Alignment.CenterHorizontally
        }))
        Spacer(Modifier.height(4.dp))
    }
}
@Composable private fun Reading(s: Studio,d: Display) {
    val font=rememberLauncherForActivityResult(OpenDocument()) { uri-> if(uri!=null)s.launch("无法加载字体") { s.app.settings.chooseFont(uri) } }
    Preview(s,d)
    SizeAlign(s,d)
    Strip {
        Chip("系统字体",d.lyricFont.isEmpty()) { s.launch { s.app.settings.chooseFont(null) } }
        Chip("选择字体文件",d.lyricFont.isNotEmpty(),Icons.Rounded.FolderOpen) {font.launch(arrayOf("*/*"))}
    }
    Sub("播放与跟随")
    Toggle("点句跳转后自动播放",d.playOnLyricSeek) { s.display { copy(playOnLyricSeek=it) } }
    Toggle("自动跟随",d.follow) { s.display { copy(follow=it) };s.player.followNow() }
    Choice(mapOf("advance" to "向下跟随","center" to "当前句居中"),d.followMode){s.display{copy(followMode=it)}}
    Toggle("手动滚动后 4 秒回到当前句",d.resumeAfterBrowse) { s.display { copy(resumeAfterBrowse=it) } }
    Sub("微调步长")
    Strip { Display.steps.forEach { ms->Chip("$ms ms",ms==d.nudgeMs) {s.display{copy(nudgeMs=ms)}} } }
    var seconds by remember(d.nudgeMs) { mutableStateOf((d.nudgeMs/1000.0).toString()) }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Field("自定义秒数 · 0.01 到 60",seconds,Modifier.weight(1f)) { seconds=it }
        TextButton({ val n=seconds.toDoubleOrNull()
            if(n==null || n !in .01..60.0)s.notice("请输入 0.01 至 60 秒") else s.display { nudgeSeconds(n) }
        }){Text("应用")}
    }
    OffsetControl(s,d)
    Hint("正值让歌词晚出现，负值让歌词提前。")
    Sub("笔记")
    Choice(mapOf("above" to "原文上方","below" to "原文下方"),d.notePosition) { s.display{copy(notePosition=it)} }
    Toggle("只显示图标，点击查看笔记",d.compactNotes) { s.display { copy(compactNotes=it) } }
}
@Composable private fun ColorPicker(label: String,hex: String,preview: @Composable (String)->Unit={},apply: (String)->Unit) {
    var value by remember { mutableStateOf(hex.uppercase()) }
    val valid=value.matches(Regex("#[a-fA-F0-9]{6}"))
    val color=if(valid)value else hex
    val channels=color.drop(1).chunked(2).map { it.toInt(16) }
    preview(color)
    Field(label,value) { value="#"+it.removePrefix("#").take(6).uppercase() }
    listOf("R","G","B").forEachIndexed { i,name ->
        Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(12.dp),Alignment.CenterVertically) {
            Label(name,size=14)
            Slider(channels[i].toFloat(),{ v ->
                value="#"+channels.mapIndexed { j,x -> if(i==j)v.roundToInt() else x }
                    .joinToString("") { it.toString(16).padStart(2,'0') }.uppercase()
            },Modifier.weight(1f),valueRange=0f..255f)
            Label(channels[i].toString(),Modifier.width(32.dp),size=14)
        }
    }
    Row(Modifier.fillMaxWidth(),Arrangement.SpaceBetween,Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(swatch(color),CircleShape).border(1.dp,ink.rule,CircleShape))
        Primary("应用颜色",enabled=valid) { apply(value) }
    }
}
@Composable private fun ContrastHint(colors: List<String>) {
    val body=contrast(colors[0],colors[1])
    val sung=contrast(colors[0],colors[2])
    Text("对比度    正文 %.2f : 1    ·    已唱 %.2f : 1".format(java.util.Locale.ROOT,body,sung),
        color=ink.muted,fontSize=13.sp,lineHeight=19.sp)
    if(minOf(body,sung)<4.5) Hint("低于 4.5 : 1，建议拉开文字和纸面的明暗差距",color=MaterialTheme.colorScheme.error)
}
private val names=mapOf("studio" to "紫灰","tide" to "海雾","amber" to "琥珀","custom" to "自定义")
@Composable private fun Colors(s: Studio,d: Display) {
    val theme=d.theme
    val colors=theme.colors()
    fun change(next: Theme)=s.display { copy(theme=next) }
    Preview(s,d)
    Row(Modifier.fillMaxWidth(),Arrangement.SpaceBetween,Alignment.CenterVertically) {
        Label(names[theme.id].orEmpty()+" · "+if(theme.mode=="dark")"深色" else "亮色",bold=true)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Chip("亮",theme.mode=="light",Icons.Rounded.LightMode) { change(theme.copy(mode="light")) }
            Chip("暗",theme.mode=="dark",Icons.Rounded.DarkMode) { change(theme.copy(mode="dark")) }
        }
    }
    names.forEach { (id,name)->
        val selected=id==theme.id
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if(selected)ink.wash else ink.sheet)
            .clickable {change(theme.copy(id=id))}.padding(horizontal=16.dp,vertical=15.dp),Arrangement.spacedBy(9.dp),Alignment.CenterVertically) {
            theme.colors(id).forEach { Box(Modifier.size(22.dp).background(swatch(it),CircleShape).border(1.dp,ink.rule,CircleShape)) }
            Label(name+"   "+id.replaceFirstChar { it.uppercase() },Modifier.weight(1f),size=16,bold=selected)
            if(selected)Icon(Icons.Rounded.CheckCircle,null,tint=ink.accent)
        }
    }
    ContrastHint(colors)
    if(theme.id=="custom") {
        val labels=listOf("纸面","正文","已唱")
        var i by remember { mutableIntStateOf(0) }
        Strip { labels.forEachIndexed { n,name-> Chip(name,n==i) { i=n } } }
        Block {
            key(theme.mode,i,colors[i]) { ColorPicker(labels[i],colors[i],preview={ hex ->
                val palette=theme.withColor(i,hex).colors()
                Row(Modifier.fillMaxWidth().background(swatch(palette[0]),RoundedCornerShape(12.dp))
                    .padding(vertical=14.dp),Arrangement.Center) {
                    Text("朝の光",color=swatch(palette[2]),fontSize=24.sp)
                    Text("を追いかけて",color=swatch(palette[1]),fontSize=24.sp)
                }
                ContrastHint(palette)
            }) {
                change(theme.withColor(i,it))
            } }
            TextButton({ change(if(theme.mode=="dark") theme.copy(custom=theme.custom.copy(dark=Palettes().dark))
                else theme.copy(custom=theme.custom.copy(light=Palettes().light))) }) { Text("重置当前明暗配色") }
        }
    }
    Sub("侧栏伴唱小人 · Asako")
    Choice(mapOf("auto" to "循环唱歌","still" to "静态","off" to "隐藏"),d.companion) {s.display { copy(companion=it) }}
}
@Composable private fun Floating(s: Studio,o: OverlayStyle) {
    fun edit(f: OverlayStyle.()->OverlayStyle) { s.prefs { copy(overlay=overlay.f()) } }
    AndroidView({ OverlayLyricView(it) },Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(Color(0xff393a48)),update={ it.show(listOf(example),2180,5000,o) })
    OverlayActions(s)
    val granted=remember(s.resume){Settings.canDrawOverlays(s.activity)}
    Cell("显示在其他应用上层",if(granted)"已授权 · 管理权限" else "开启后可在音乐应用上方练唱",Icons.Rounded.Layers) {
        s.launch { s.activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+s.activity.packageName))) }
    }
    Hint("预览只在咏伴内显示。系统浮窗可拖动，锁定后触摸会穿透；从通知、快捷磁贴或这里解锁。部分系统窗口会挡住歌词。")
    Sub("显示内容")
    FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Chip("原文",o.original) { edit { copy(original=!original) } }
        Chip("注音",o.reading) { edit { copy(reading=!reading) } }
        Chip("罗马音",o.roman) { edit { copy(roman=!roman) } }
        Chip("译文",o.translation) { edit { copy(translation=!translation) } }
        Chip("阴影",o.shadow) { edit { copy(shadow=!shadow) } }
        Chip("描边",o.stroke) { edit { copy(stroke=!stroke) } }
    }
    @Composable fun scale(title: String,n: Int,range: ClosedFloatingPointRange<Float>,save: (Int)->Unit) {
        var draft by remember(n) { mutableFloatStateOf(n.toFloat()) }
        Label("$title  ${draft.roundToInt()}",size=15)
        Slider(draft,{draft=it},valueRange=range,onValueChangeFinished={save(draft.roundToInt())})
    }
    scale("字号",o.size,18f..56f) { edit {copy(size=it)} }
    scale("底板不透明度 %",o.opacity,0f..100f) { edit {copy(opacity=it)} }
    Choice(alignments,o.align){edit {copy(align=it)}}
    Sub("配色")
    var index by remember { mutableIntStateOf(-1) }
    val labels=listOf("原文","已唱","注音","译文","底板")
    val swatches=listOf(o.ink,o.highlight,o.note,o.trans,o.paper)
    labels.forEachIndexed { i,name->
        Cell(name,tail={Box(Modifier.size(28.dp).background(swatch(swatches[i]),CircleShape).border(1.dp,ink.rule,CircleShape))}) {
            index=if(index==i)-1 else i
        }
        if(index==i)Block {
            ColorPicker(name,swatches[i]) { color ->
                edit { when(i) {
                    0->copy(ink=color);1->copy(highlight=color);2->copy(note=color)
                    3->copy(trans=color);else->copy(paper=color)
                } }
                index=-1
            }
        }
    }
}

private fun bytes(n: Long)="%.2f MiB".format(java.util.Locale.ROOT,n/1048576.0)
@Composable private fun Backup(s: Studio) {
    var pending by remember { mutableStateOf<Uri?>(null) }
    var clear by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val size by produceState(0L,s.revision) { value=withContext(Dispatchers.IO) { s.app.cache.size() } }
    val save=rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri->
        if(uri!=null)s.launch("备份导出失败") {
            busy=true
            try { s.app.settings.exportZip(uri);s.notice("备份已导出") } finally { busy=false }
        }
    }
    val restore=rememberLauncherForActivityResult(OpenDocument()) { pending=it }
    if(pending!=null) Confirm("替换当前数据？","将用备份覆盖曲库、练唱稿、读音修正、设置和缓存。建议先导出当前备份。桌面音频需要重新定位。",
        {pending=null},"恢复") {
        val uri=requireNotNull(pending);pending=null
        s.launch("无法恢复，请检查备份格式") {
            busy=true
            try {
                s.app.settings.importZip(uri);s.revision++
                val p=s.now
                if(p.selected.isNotEmpty())s.player.select(p.selected)
                s.notice("已恢复备份")
            } finally { busy=false }
        }
    }
    if(clear) Confirm("清理下载缓存？","曲库、练唱稿和原始文件都会保留。",{clear=false},"清理") {
        clear=false
        s.launch { withContext(Dispatchers.IO){s.app.cache.clear()};s.revision++ }
    }
    Hint("与桌面版 0.13.0 共用 utatomo/1 ZIP。备份含个人练唱稿和曲库记录，不含音频文件。")
    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth()) else {
        Cell("导出备份",icon=Icons.Rounded.Archive) {save.launch("Utatomo.zip")}
        Cell("从备份恢复",icon=Icons.Rounded.Restore) {restore.launch(arrayOf("*/*"))}
        Cell("清理下载缓存",bytes(size),Icons.Rounded.CleaningServices) {clear=true}
    }
}
