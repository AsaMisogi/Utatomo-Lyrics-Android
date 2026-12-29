package `fun`.asogi.utatomo.ui.kanji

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
import androidx.compose.foundation.lazy.*
import androidx.compose.ui.text.font.FontFamily
import `fun`.asogi.utatomo.core.kanji.*
import `fun`.asogi.utatomo.data.dictionary

@Composable fun DictionaryScreen(s: Studio,initial: String,back: ()->Unit,target: String?=null,fill: (String)->Unit={}) {
    var q by remember { mutableStateOf(initial.take(96)) }
    var kind by remember { mutableStateOf("") }
    var load by remember(q,kind) { mutableIntStateOf(0) }
    var detail by remember(q,kind) { mutableStateOf<Entry?>(null) }
    var result by remember(q,kind) { mutableStateOf<Page?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(q,kind,load) {
        failed=false
        if(q.isBlank())return@LaunchedEffect
        val previous=result?.entries.orEmpty()
        if(previous.isEmpty())delay(220)
        loading=true
        val term=q
        val filter=Kind.entries.find { k-> k.name==kind }
        try {
            val next=withContext(Dispatchers.IO) {
                s.app.dictionary().use { it.search(term,filter,previous.size) }
            }
            result=Page(previous+next.entries,next.total,0)
        } catch(e: CancellationException) { throw e } catch(_: Exception) {
            failed=true
            if(previous.isNotEmpty())s.notice("词库读取失败，请重试")
        } finally { loading=false }
    }
    fun pick(e: Entry,v: String) {
        val value=pickReading(e.text,v,target)
        if(target==null) s.copy(value) else { fill(value);back() }
    }
    Screen(if(target==null)"离线日语字典" else "为「$target」选读音",back) {
        SearchField(q,"汉字、词语、假名或罗马音") { q=it.take(96) }
        Choice(linkedMapOf("" to "全部","KUN" to "训读","ON" to "音读","NAME" to "名乘","WORD" to "词语"),kind) { kind=it }
        val found=result
        if(found!=null && found.total>0) Hint("共 ${found.total} 项")
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                q.isBlank() -> Column(Modifier.align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally) {
                    Text("歌",color=ink.accent,fontFamily=FontFamily.Serif,fontSize=80.sp)
                    Hint("试着搜一个音，找回想唱的字。")
                    Row(Modifier.padding(top=16.dp),Arrangement.spacedBy(8.dp)) {
                        listOf("光","明日","うた","sora").forEach { Chip(it) { q=it } }
                    }
                }
                failed && found==null -> TextButton({load++}) { Text("词库读取失败，点击重试") }
                found==null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                found.total==0 -> Hint("没有匹配结果，换一个读音试试")
                else -> key(q,kind) {
                    val list=rememberLazyListState()
                    LazyColumn(Modifier.fillMaxSize().fadingEdges(list,ink.page,bottom=64.dp),
                        state=list,contentPadding=PaddingValues(bottom=40.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(found.entries) { index,e ->
                            if(index>0 && e.kind==Kind.WORD && found.entries[index-1].kind!=Kind.WORD)
                                Sub("相关词语")
                            val expanded=detail==e || (detail==null && index==0)
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .background(if(expanded)ink.sheet else Color.Transparent).padding(horizontal=13.dp,vertical=5.dp)) {
                                Row(Modifier.fillMaxWidth().clickable { detail=if(expanded) Entry("",null) else e }.padding(vertical=8.dp),
                                    Arrangement.spacedBy(14.dp),Alignment.CenterVertically) {
                                    Text(e.text,color=if(expanded)ink.accent else ink.text,fontSize=if(expanded)34.sp else 23.sp,
                                        fontFamily=FontFamily.Serif,modifier=Modifier.widthIn(max=150.dp))
                                    Column(Modifier.weight(1f)) {
                                        if(e.strokes>0) Label("${e.strokes} 画",color=ink.muted,size=13)
                                        Hint(e.gloss.ifBlank { e.readings.firstOrNull()?.let { it.first+" · "+it.second }.orEmpty() })
                                    }
                                    Icon(if(expanded)Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,null,tint=ink.muted)
                                }
                                if(expanded) {
                                    listOf("训读" to e.kun,"音读" to e.on,"名乘" to e.name).forEach { (label,values)->
                                        if(values.isNotEmpty()) {
                                            Row(Modifier.fillMaxWidth().padding(vertical=6.dp)) {
                                                Hint(label,Modifier.width(46.dp).padding(top=9.dp))
                                                FlowRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(6.dp),
                                                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                                    values.forEach { Chip(it,true,pad=11.dp) { pick(e,it) } }
                                                }
                                            }
                                        }
                                    }
                                    e.readings.forEach { (sound,meaning)->
                                        Cell(sound,meaning,tail={Icon(if(target==null)Icons.Rounded.ContentCopy else Icons.AutoMirrored.Rounded.Reply,null)}) { pick(e,sound) }
                                    }
                                    if(e.kind!=Kind.WORD) TextButton({q=e.text;kind="WORD"},contentPadding=PaddingValues(0.dp)) {
                                        Text("查看含「${e.text}」的词语")
                                    }
                                    Hint(if(target==null)"点读音复制" else "点读音填回草稿",Modifier.padding(vertical=9.dp))
                                }
                            }
                        }
                        if(found.hasMore) item { LoadMore(loading) { load++ } }
                    }
                }
            }
        }
        Text("EDRDG · KANJIDIC2 / JMdict · CC BY-SA 4.0",Modifier.padding(bottom=12.dp),
            color=ink.page.mix(ink.text,.56f),fontSize=12.sp,lineHeight=16.sp)
    }
}
