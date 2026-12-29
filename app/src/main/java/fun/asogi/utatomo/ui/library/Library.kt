package `fun`.asogi.utatomo.ui.library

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
import kotlinx.coroutines.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.media.coordinator.Playback
import `fun`.asogi.utatomo.media.coordinator.SAMPLE_TITLE
import `fun`.asogi.utatomo.media.local.SAMPLE
import `fun`.asogi.utatomo.ui.player.Heart
import `fun`.asogi.utatomo.ui.sources.*

// 旧收藏和导入的备份可能保存了旧版示例名；只更新内置音频的显示标题。
internal val Track.libraryTitle get()=if(path==SAMPLE) SAMPLE_TITLE else title

private fun Studio.write(block: LibraryRepository.()->Unit,after: ()->Unit={}) {
    launch("曲库操作失败，请重试") {
        withContext(Dispatchers.IO) { app.library.block() }
        revision++;after()
    }
}
@Composable private fun NameDialog(s: Studio,item: Playlist?,close: ()->Unit,done: (String)->Unit) {
    var name by remember { mutableStateOf(item?.name.orEmpty()) }
    AlertDialog(close,title={Text(if(item==null)"新建歌单" else "重命名歌单")},
        text={Field("歌单名称",name) { name=it.take(80) }},
        confirmButton={TextButton({
            var id=item?.id.orEmpty()
            s.write({ if(item==null)id=createPlaylist(name) else rename(item.id,name) }) { done(id);close() }
        },enabled=name.isNotBlank()){Text("保存")}},dismissButton={TextButton(close){Text("取消")}})
}
@Composable fun ListPicker(s: Studio,t: Track,close: ()->Unit) {
    var new by remember { mutableStateOf(false) }
    val lists by produceState(emptyMap<Playlist,Boolean>(),s.revision,t.key) {
        value=withContext(Dispatchers.IO) { s.app.library.listsFor(t.key) }
    }
    Label("加入歌单",size=22,bold=true)
    Hint(t.libraryTitle)
    fun put(id: String) { s.write({add(listOf(t),id)}) { s.notice("已添加");close() } }
    Cell("全部曲目",icon=Icons.Rounded.LibraryMusic) { put("") }
    lists.forEach { (item,member)->
        Cell(item.name,if(member)"已加入 · 点击移出" else "",Icons.AutoMirrored.Rounded.QueueMusic,
            tail={ Icon(if(member)Icons.Rounded.CheckCircle else Icons.Rounded.Add,null,tint=ink.accent) }) {
            if(member)s.write({ membership(item.id,t.key,false) }) { s.notice("已移出歌单");close() }
            else put(item.id)
        }
    }
    Cell("新建歌单",icon=Icons.Rounded.Add) { new=true }
    if(new)NameDialog(s,null,{new=false},::put)
}

internal fun LibraryPage.append(next: LibraryPage): LibraryPage {
    require(next.page==page+1)
    return next.copy(tracks=(tracks+next.tracks).distinctBy { it.key },unavailable=unavailable+next.unavailable)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun LibraryScreen(s: Studio,p: Playback) {
    var view by remember { mutableStateOf(if(s.recent)"recent" else "library") }
    var id by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    var data by remember(view,id,source,query) { mutableStateOf<LibraryPage?>(null) }
    var load by remember(view,id,source,query) { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    val revision=Triple(s.revision,p.generation,p.playing)
    var loadedRevision by remember { mutableStateOf<Triple<Int,Long,Boolean>?>(null) }
    var action by remember { mutableStateOf("") }
    var track by remember { mutableStateOf<Track?>(null) }
    val recent=view=="recent"
    val selected=data?.playlists?.find { it.id==id }
    val sources=linkedMapOf("all" to "全部","local" to "本地","netease" to "网易云","other" to "其他")
    val relocate=rememberLauncherForActivityResult(OpenDocument()) { uri ->
        val t=track
        if(uri!=null && t!=null)s.launch("文件不可用，未更改原记录") {
            s.app.relocate(t.key,uri);s.revision++;s.notice("已重新定位")
        }
    }
    fun show(v: String,key: String="") { view=v;id=key }
    fun dismiss(){ action="" }
    LaunchedEffect(view,id,source,query,load,revision) {
        loading=true
        val before=data
        if(before==null && query.isNotBlank())delay(270)
        try {
            val request=view
            val filter=source
            val terms=query
            val playlist=id
            val append=before!=null && revision==loadedRevision
            data=withContext(Dispatchers.IO) {
                fun fetch(at: Int)=s.app.library.query(request,filter,terms,playlist,at)
                if(append) before.append(fetch(before.page+1))
                else {
                    // 收藏、移除等操作可能改变排序；刷新已读页数而不是跳回首页。
                    var refreshed=fetch(0)
                    while(refreshed.page<(before?.page ?: 0) && refreshed.tracks.size<refreshed.total) {
                        ensureActive()
                        refreshed=refreshed.append(fetch(refreshed.page+1))
                    }
                    refreshed
                }
            }
            loadedRevision=revision
        } catch(e: CancellationException){throw e} catch(_: Exception){s.notice("曲库读取失败")}
        finally { loading=false }
    }
    if(action=="online") {
        BackHandler { dismiss() }
        SearchScreen(s,id,::dismiss);return
    }
    Screen(if(recent)"最近播放" else "曲库收藏",s::close,action={
        if(recent) Glyph(Icons.Rounded.DeleteSweep,"清除当前来源历史") {action="clear"}
        else Glyph(Icons.Rounded.Add,"添加歌曲") {action="add"}
    }) {
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            for((v,title) in linkedMapOf("library" to "全部曲目","loved" to "最爱","recent" to "最近","playlist" to "歌单")) {
                val active=view==v
                Column(Modifier.weight(1f).selectable(active,role=Role.Tab) {
                    if(v=="playlist")action="playlists" else show(v)
                },horizontalAlignment=Alignment.CenterHorizontally) {
                    Label(title,Modifier.padding(vertical=10.dp),if(active)ink.accent else ink.muted,bold=active)
                    Box(Modifier.size(28.dp,3.dp).background(if(active)ink.accent else Color.Transparent,CircleShape))
                }
            }
        }
        if(selected!=null) Row(verticalAlignment=Alignment.CenterVertically) {
            Label(selected.name,Modifier.weight(1f),size=19,bold=true)
            Glyph(Icons.Rounded.Edit,"重命名") {action="rename"}
            Glyph(Icons.Rounded.DeleteOutline,"删除歌单") {action="delete"}
        }
        SearchField(query,"歌名、歌手、专辑或文件名") { query=it.take(256) }
        Choice(sources,source) { source=it }
        val result=data
        if(result==null) {
            if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else TextButton({load++}) { Text("重新读取曲库") }
        }
        else {
            if(result.total==0) Column(Modifier.weight(1f).fillMaxWidth(),Arrangement.Center,Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.LibraryMusic,null,Modifier.size(54.dp),ink.accent)
                Hint(when { query.isNotBlank()->"没有匹配的曲目";recent->"播放过的歌曲会出现在这里";else->"这里还没有歌曲" },Modifier.padding(14.dp))
                Primary("添加歌曲") {action="add"}
            } else key(query,id,source,view) {
                Hint("共 ${result.total} 首",Modifier.padding(top=4.dp))
                val list=rememberLazyListState()
                LazyColumn(Modifier.weight(1f).fadingEdges(list,ink.page),state=list,contentPadding=PaddingValues(bottom=40.dp)) {
                    items(result.tracks,key={it.key}) { t->
                        val lost=t.key in result.unavailable
                        Row(Modifier.fillMaxWidth().clickable {
                            if(lost) {track=t;relocate.launch(arrayOf("audio/*"))} else s.play(t)
                        }.padding(vertical=11.dp),verticalAlignment=Alignment.CenterVertically) {
                            val on=t.key==p.track?.key
                            Box(Modifier.size(43.dp).background(if(on)ink.wash else ink.sheet,RoundedCornerShape(13.dp)),Alignment.Center) {
                                Icon(when { lost->Icons.Rounded.LinkOff;on->Icons.Rounded.GraphicEq
                                    t.source=="local"->Icons.Rounded.MusicNote;else->Icons.Rounded.CloudQueue },null,tint=ink.accent)
                            }
                            Column(Modifier.weight(1f).padding(start=12.dp)) {
                                Label(t.libraryTitle,color=if(on)ink.accent else ink.text,bold=true)
                                Label(if(lost)"文件失效 · 重新定位" else listOf(t.artist,when {
                                    t.source=="local"->"本地";t.songId.isNotEmpty()->"网易云";else->"手机音乐" },
                                    stamp(t.duration)).filter(String::isNotBlank).joinToString(" · "),color=ink.muted,size=13)
                            }
                            Heart(s,t,t.favorite)
                            Glyph(Icons.Rounded.MoreVert,"歌曲操作") { track=t;action="track" }
                        }
                    }
                    if(result.tracks.size<result.total) item { LoadMore(loading) { load++ } }
                }
            }
        }
    }
    val t=track
    when(action) {
        "new","rename" -> NameDialog(s,if(action=="new")null else selected,::dismiss) {show("playlist",it)}
        "clear" -> Confirm("清除${sources[source]}播放历史？","保留曲库收藏与歌单。",::dismiss,"清除") {
            s.write({clearHistory(source)},::dismiss)
        }
        "delete" -> Confirm("删除「${selected?.name}」？","歌曲仍在曲库里。",::dismiss,"删除") {
            s.write({deletePlaylist(id)}) {show("library");dismiss()}
        }
        "remove" -> if(t!=null)Confirm(if(recent)"移除这条播放记录？" else "从曲库移除「${t.libraryTitle}」？",
            if(recent)"不影响收藏与歌单。" else "同时移出最爱与歌单，不会删除音频文件。",::dismiss,"移除") {
            s.write({remove(t.key,recent)},::dismiss)
        }
        "playlists","track","add","lists" -> ModalBottomSheet(::dismiss,containerColor=ink.page) {
            Column(Modifier.paperScroll().padding(horizontal=22.dp,vertical=12.dp)) {
                when(action) {
                    "playlists" -> {
                        Cell("新建歌单",icon=Icons.Rounded.Add) {action="new"}
                        data?.playlists?.forEach { list ->
                            Cell(list.name,"${data?.playlistCounts?.get(list.id) ?: 0} 首",Icons.AutoMirrored.Rounded.QueueMusic) {
                                show("playlist",list.id);dismiss()
                            }
                        }
                    }
                    "add" -> {
                        AudioChoice(s,id,true)
                        AudioChoice(s,id,true,true)
                        Cell("添加网易云歌曲","搜索、歌曲 ID 或链接",Icons.Rounded.CloudQueue) {action="online"}
                    }
                    "lists" -> if(t!=null)ListPicker(s,t,::dismiss)
                    else -> if(t!=null) {
                        Label(t.libraryTitle,size=20,bold=true)
                        Cell("加入 / 移出歌单",icon=Icons.AutoMirrored.Rounded.PlaylistAdd) {action="lists"}
                        if(id.isNotEmpty())Cell("移出当前歌单",icon=Icons.Rounded.RemoveCircleOutline) {
                            s.write({membership(id,t.key,false)},::dismiss)
                        }
                        if(t.source=="local") Cell("重新定位",icon=Icons.Rounded.FolderOpen) {
                            dismiss();relocate.launch(arrayOf("audio/*"))
                        }
                        Cell(if(recent)"移除播放记录" else "从曲库移除",icon=Icons.Rounded.DeleteOutline) {action="remove"}
                    }
                }
            }
        }
    }
}
