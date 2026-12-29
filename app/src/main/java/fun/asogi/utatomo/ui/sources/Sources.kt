package `fun`.asogi.utatomo.ui.sources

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
import `fun`.asogi.utatomo.ui.*
import `fun`.asogi.utatomo.ui.player.FineSlider
import kotlinx.coroutines.*
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.lazy.*
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.core.backup.Track
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.media.coordinator.*
import `fun`.asogi.utatomo.media.external.*
import kotlin.math.roundToInt

@Composable fun AudioChoice(s: Studio,playlist: String="",addOnly: Boolean=false,folder: Boolean=false) {
    val files=rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
        if(uris.isNotEmpty()) s.launch("无法读取音频，请重新授权") {
            val list=withContext(Dispatchers.IO) {
                val result=uris.map { s.app.audio.pick(it) }
                s.app.library.add(result.map { it.track },playlist)
                result
            }
            s.revision++
            if(addOnly) s.notice("已加入 ${list.size} 首") else { s.player.local(list.first());s.close() }
        }
    }
    val tree=rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        if(uri!=null) s.launch("无法读取目录") {
            val list=s.app.addDirectory(uri,playlist)
            s.revision++
            if(list.isEmpty()) s.notice("这个目录没有可用的音频")
            else if(addOnly) s.notice("已加入 ${list.size} 首") else { s.player.local(list.first());s.close() }
        }
    }
    if(folder) Cell("选择音频目录","配对同名 LRC、YRC、TXT 与 .zh.lrc / .trans.lrc 译文",Icons.Rounded.FolderOpen) { tree.launch(null) }
    else Cell(if(addOnly)"添加本地音频" else "打开本地音频","支持多选，自动加入曲库",Icons.Rounded.AudioFile) { files.launch(arrayOf("audio/*")) }
}
@Composable fun NotificationAccess(s: Studio) {
    val granted=listenerAccess(s)
    Cell("通知使用权",if(granted)"已授权 · 管理播放器连接" else "未授权 · 允许读取播放器的曲名和进度",
        Icons.Rounded.NotificationsNone) {
        if(granted) s.activity.systemSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) else s.activity.followMusic()
    }
}
@Composable fun SizeAlign(s: Studio,d: Display) {
    var draftSize by remember(d.size) { mutableFloatStateOf(d.size.toFloat()) }
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Label("字号  ${draftSize.roundToInt()}",size=15)
        FineSlider(draftSize,{draftSize=it},Modifier.weight(1f),"字号",20f..64f) {
            s.display { copy(size=draftSize.roundToInt()) }
        }
    }
    Choice(alignments,d.align) { s.display { copy(align=it) } }
}
@Composable fun Sources(s: Studio,p: Playback,d: Display,dest: Panel) {
    val track=p.track
    val version=p.versions.find { it.id==p.selected }
    when(dest) {
        Panel.Local -> {
            Label("打开本地歌曲",size=22,bold=true)
            AudioChoice(s)
            AudioChoice(s,folder=true)
        }
        Panel.Tools -> {
            Label("谱面排版",size=22,bold=true)
            ReadingChips(s,d)
            `fun`.asogi.utatomo.ui.player.OffsetControl(s,d)
            SizeAlign(s,d)
            Cell("版本与跟随",version?.label.orEmpty(),Icons.Rounded.Layers) { s.open(Panel.Versions) }
            Cell("阅读与播放",icon=Icons.Rounded.Tune) { s.open(Panel.Reading) }
        }
        Panel.Import -> {
            Label("导入歌词",size=22,bold=true)
            val file=rememberLauncherForActivityResult(OpenDocument()) { uri ->
                if(uri!=null) s.launch("歌词无法读取") {
                    val content=withContext(Dispatchers.IO) { s.app.audio.text(uri) }
                    if(!p.accepts(s.now,false)) s.notice("曲目已切换，请重新导入") else s.importText(content,"本地歌词")
                }
            }
            val translation=rememberLauncherForActivityResult(OpenDocument()) { uri ->
                if(uri!=null && version!=null) s.launch("译文无法读取") {
                    val text=withContext(Dispatchers.IO) { s.app.audio.text(uri) }
                    if(s.now.accepts(p)) s.importText(version.text,"${version.label} · 自选译文",text)
                    else s.notice("版本已切换，请重新导入")
                }
            }
            Cell("选择歌词文件","LRC、YRC 或纯文本",Icons.Rounded.FileOpen) { file.launch(arrayOf("*/*")) }
            Cell("导入译文",if(version!=null)"配对当前版本，保留原谱" else "请先打开歌词",Icons.Rounded.Translate) {
                if(version!=null) translation.launch(arrayOf("*/*")) else s.notice("请先打开歌词")
            }
            Cell("粘贴歌词","支持时间标签和括号注音",Icons.Rounded.ContentPaste) { s.open(Panel.Paste) }
        }
        Panel.Versions -> {
            Label(track?.title ?: "播放信息",size=22,bold=true)
            if(track==null) Cell("选择播放来源",icon=Icons.Rounded.Headphones) { s.open(Panel.Sources) }
            else {
                val accuracy=when(p.accuracy) { Accuracy.SYNCED->"同步进度";Accuracy.UNTIMED->"无进度";else->"估算进度" }
                Block {
                    Hint(listOf(track.artist,track.album,stamp(p.anchor.duration)).filter(String::isNotBlank).joinToString(" · "))
                    Hint(p.label()+" · "+accuracy+if(p.mode==Mode.EXTERNAL)" · MediaSession" else "")
                    if(version!=null) Hint("谱面来源  "+version.source.ifBlank { version.label })
                    if(neteaseId(track.songId).isNotEmpty()) Chip("在网易云打开",icon=Icons.AutoMirrored.Rounded.OpenInNew) {
                        if(!s.activity.openNetease(track.songId)) s.notice("找不到网易云或浏览器")
                    }
                }
            }
            Sub("歌词版本")
            p.versions.forEach { v ->
                val quality=when { v.quality==2 || v.text.contains(Regex("""\(\d+,\d+,\d+\)"""))->"逐字";v.quality==1 || v.text.contains('[')->"逐行";else->"纯文本" }
                val issues=v.timingIssues
                Cell(v.label,"$quality · ${v.characters} 字 · "+(if(issues.isEmpty())"时间轴未见异常" else "${issues.size} 处异常 · "+stamp(issues.first().start)),
                    tail={ if(v.id==p.selected)Icon(Icons.Rounded.CheckCircle,null,tint=ink.accent) }) {
                    if(v.id!=p.selected)s.player.select(v.id)
                    s.close()
                }
            }
            Strip {
                Chip("搜歌词",icon=Icons.Rounded.Search) { s.query=track?.title.orEmpty();s.open(Panel.Search) }
                Chip("导入",icon=Icons.Rounded.FileOpen) { s.open(Panel.Import) }
            }
            if(p.lines.isNotEmpty()) Cell("补充中文机译","仅发送缺译句至 Google 翻译或 MyMemory",Icons.Rounded.Translate) {
                s.player.translate();s.close()
            }
            Toggle("自动跟随",d.follow) { s.display { copy(follow=it) };s.player.followNow() }
            Choice(mapOf("advance" to "向下跟随","center" to "当前句居中"),d.followMode) { s.display { copy(followMode=it) } }
        }
        else -> {
            Label("来源与连接",size=23,bold=true)
            if(track!=null) Cell(track.title,"${p.label()} · "+track.artist,Icons.Rounded.MusicNote) { s.open(Panel.Versions) }
            Sub("跟随手机音乐")
            NotificationAccess(s)
            Cell("自动选择播放器",if(p.connections.sources.isEmpty())"打开手机音乐应用并播放一首歌" else "优先跟随最近播放的音乐",Icons.Rounded.Sync) {
                if(s.activity.listenerEnabled() && p.connections.sources.isNotEmpty()) { s.player.external(); s.close() }
                else s.activity.followMusic()
            }
            p.connections.sources.forEach { src ->
                val locked=p.locked==src.key
                Cell(src.appName,listOf(src.meta.title,src.meta.artist).filter { it.isNotBlank() }.joinToString(" · "),
                    if(p.source==src.key)Icons.Rounded.Equalizer else Icons.Rounded.MusicNote,
                    tail={ Glyph(if(locked)Icons.Rounded.Lock else Icons.Rounded.LockOpen,if(locked)"解除锁定" else "锁定播放器") {
                        s.player.external(src.key,!locked);s.haptic()
                    } }) { s.player.external(src.key);s.close() }
            }
            Sub("在 Utatomo 里练唱")
            AudioChoice(s)
            AudioChoice(s,folder=true)
            Cell("体验随包示例","40 秒 · 日语与英语",Icons.Rounded.PlayCircle) { s.player.sample(true);s.close() }
            Cell("手动时钟","不播放音频，按时间标签走谱",Icons.Rounded.Timer) {
                val options=p.versions.sortedByDescending { it.id==p.selected }
                s.player.manual(track ?: `fun`.asogi.utatomo.data.storage.track("手动练唱"),options,s.player.position)
                if(options.isEmpty()) s.open(Panel.Import) else s.close()
            }
        }
    }
}

@Composable fun PasteDialog(s: Studio) {
    var content by remember { mutableStateOf("") }
    AlertDialog(s::close,title={ Text("粘贴歌词") },text={
        Column(Modifier.verticalScroll(rememberScrollState()),Arrangement.spacedBy(10.dp)) {
            Hint("每行一句。写成 光（ひかり） 可指定读音；保留 [00:05.00] 即可跟随播放。")
            Field("歌词",content,lines=6) { content=it }
        }
    },confirmButton={TextButton({s.importText(content,"粘贴歌词")},enabled=content.isNotBlank()){Text("导入并注音")}},
        dismissButton={TextButton(s::close){Text("取消")}})
}
fun songId(input: String): String {
    val t=input.trim()
    neteaseId(t).takeIf(String::isNotBlank)?.let { return it }
    return Regex("""(?i)https?://(?:y\.)?music\.163\.com/(?:#/)?(?:m/)?song(?:\?[^#\s]*?\bid=|/)([1-9]\d{0,19})(?!\d)""")
        .find(t)?.groupValues?.get(1).orEmpty()
}
@Composable fun SearchScreen(s: Studio,playlist: String?=null,back: ()->Unit=s::close) {
    var query by remember { mutableStateOf(if(playlist==null)s.query else "") }
    var songs by remember { mutableStateOf(emptyList<Song>()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("输入歌名、网易云歌曲 ID 或分享链接") }
    val scope=rememberCoroutineScope()
    fun search() {
        val q=query.trim()
        scope.launch {
            busy=true; songs=emptyList()
            try {
                val id=songId(q)
                songs=if(id.isNotEmpty()) listOf(s.app.remote.detail(id).song) else s.app.remote.search(q)
                message=if(songs.isEmpty()) "没有匹配的歌曲" else "网易云音乐 · ${songs.size} 个结果"
            } catch(e: CancellationException) { throw e }
            catch(_: Exception) { message="搜索失败，检查网络后重试" }
            finally { busy=false }
        }
    }
    Screen(if(playlist==null)"搜歌词" else "添加网易云歌曲",back) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Field("歌名、ID 或链接",query,Modifier.weight(1f)) { query=it.take(1024) }
            Glyph(Icons.Rounded.Search,"搜索",enabled=!busy && query.isNotBlank(),act=::search)
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Hint(message)
        val results=rememberLazyListState()
        LazyColumn(Modifier.fadingEdges(results,ink.page),state=results,contentPadding=PaddingValues(bottom=36.dp)) {
            items(songs) { song ->
                Cell(song.title,song.artist+" · "+song.album+" · "+stamp(song.duration),
                    if(playlist==null)Icons.Rounded.MusicNote else Icons.Rounded.AddCircleOutline) {
                    val t=track(song.title,song.artist,song.album,song.duration,id=song.id)
                    if(playlist!=null) s.launch("未添加到曲库") {
                        withContext(Dispatchers.IO) { s.app.library.add(listOf(t),playlist) }
                        s.revision++;s.notice("已加入曲库");back()
                    } else {
                        if(s.now.track==null || s.now.mode==Mode.MANUAL) s.player.manual(t,emptyList())
                        s.player.online(song,songs);s.close()
                    }
                }
            }
        }
    }
}
