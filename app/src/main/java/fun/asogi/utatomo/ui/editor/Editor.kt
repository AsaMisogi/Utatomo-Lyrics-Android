package `fun`.asogi.utatomo.ui.editor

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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.editing.*
import `fun`.asogi.utatomo.media.coordinator.Playback
import `fun`.asogi.utatomo.ui.kanji.DictionaryScreen

private class Draft(val line: Line,word: Int) {
    val editor=WordEditor(line).apply { select(word.coerceIn(parts.indices)) }
    var revision by mutableIntStateOf(0)
    var wordDirty by mutableStateOf(false)
    var original by mutableStateOf(TextFieldValue(line.segments.original.ifEmpty { line.text }))
    var kana by mutableStateOf(TextFieldValue(line.segments.kana))
    var roman by mutableStateOf(TextFieldValue(line.segments.roman))
    var originalDirty by mutableStateOf(false)
    var notes by mutableStateOf(line.segments.notes.orEmpty())
    var tag by mutableStateOf("")
    var editing by mutableIntStateOf(-1)
    val dirty get()=wordDirty || originalDirty || kana.text!=line.segments.kana ||
        roman.text!=line.segments.roman || notes!=line.segments.notes.orEmpty() || tag.isNotBlank()
    fun change(block: WordEditor.()->Unit) {
        editor.block()
        revision++
        wordDirty=true
        val f=editor.fields()
        val text=f.parts.orEmpty().joinToString("") { it.text }
        original=TextFieldValue(text.glyphs().mapIndexed { i,c -> (if(i in f.cuts)"/" else "")+c }.joinToString(""))
        originalDirty=false
    }
    fun applyTag() {
        val list=notes.toMutableList()
        if(editing in list.indices)list[editing]=tag else list.add(tag)
        notes=noteTags(list)
        tag="";editing=-1
    }
    fun fields(): Edit {
        if(tag.isNotBlank())applyTag()
        val base=when {
            originalDirty -> Edit(original=original.text,clearText=original.text.isBlank())
            wordDirty -> editor.fields()
            else -> line.segments
        }
        return editFields(line,base.copy(kana=kana.text,roman=roman.text,notes=notes))
    }
}

@Composable fun Editor(s: Studio,p: Playback) {
    var i by remember { mutableIntStateOf(s.line) }
    var tab by remember { mutableIntStateOf(s.tab) }
    val line=p.lines.getOrNull(i) ?: return
    var draft by remember(i) { mutableStateOf(Draft(line,if(i==s.line)s.word else 0)) }
    var dictionary by remember { mutableStateOf<String?>(null) }
    var next by remember { mutableStateOf<Int?>(null) }
    var restoring by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    fun go(n: Int) { if(n<0)s.close() else i=n }
    fun leave(n: Int) { if(!saving) { if(draft.dirty)next=n else go(n) } }
    fun save(reset: Boolean) {
        try {
            if(draft.tag.isNotBlank())draft.applyTag()
            val fields=if(reset)Edit(notes=draft.notes) else draft.fields()
            saving=true
            s.player.edit(i,fields) { ok->
                saving=false
                if(ok) { s.haptic();s.notice(if(reset)"已恢复原句" else "本句已保存");s.close() }
            }
        } catch(e: IllegalArgumentException) { s.notice(e.message ?: "请检查本句内容") }
    }
    BackHandler { if(dictionary!=null)dictionary=null else leave(-1) }
    val target=dictionary
    if(target!=null) {
        DictionaryScreen(s,target,{dictionary=null},target) { sound ->
            draft.change { setReading(sound,parts[selected].roman) }
        }
        return
    }
    if(next!=null) Confirm("放弃本句修改？","未保存的内容会丢失。",{next=null},"放弃") { go(next!!);next=null }
    if(restoring) Confirm("恢复原句？","还原文字、读音与换气点，保留笔记标签。",{restoring=false},"恢复") {
        restoring=false;save(true)
    }
    Screen("编辑练唱谱",{ leave(-1) },action={
        Glyph(Icons.Rounded.ChevronLeft,"上一句",enabled=i>0) { leave(i-1) }
        Label("${i+1} / ${p.lines.size}",size=14)
        Glyph(Icons.Rounded.ChevronRight,"下一句",enabled=i<p.lines.lastIndex) { leave(i+1) }
    }) {
        Column(Modifier.weight(1f).paperScroll().padding(bottom=24.dp),Arrangement.spacedBy(12.dp)) {
            Text(line.text.ifBlank { "间奏" },fontSize=21.sp,lineHeight=31.sp,fontWeight=FontWeight.SemiBold)
            Hint(listOfNotNull(line.start?.let { stamp(it,true) },line.translation).filter(String::isNotEmpty).joinToString("    "))
            Row(Modifier.fillMaxWidth().clip(CircleShape).background(ink.soft).padding(4.dp)) {
                listOf("逐词","整句","笔记").forEachIndexed { n,name ->
                    Box(Modifier.weight(1f).clip(CircleShape).background(if(tab==n)ink.page else Color.Transparent)
                        .clickable { tab=n }.padding(vertical=10.dp),Alignment.Center) {
                        Label(name,color=if(tab==n)ink.accent else ink.muted,bold=tab==n)
                    }
                }
            }
            when(tab) {
                0 -> if(draft.originalDirty) {
                    Hint("整句原文有变动，保存后会重新分词。")
                    TextButton({draft.originalDirty=false;draft.original=TextFieldValue(line.segments.original.ifEmpty { line.text })}) {Text("放弃整句原文修改，继续逐词编辑")}
                } else Words(s,draft) { dictionary=it }
                1 -> {
                    fun insert(v: TextFieldValue): TextFieldValue {
                        val at=v.selection.start
                        return TextFieldValue(v.text.substring(0,at)+"/"+v.text.substring(at),TextRange(at+1))
                    }
                    @Composable fun part(title: String,value: TextFieldValue,set: (TextFieldValue)->Unit) {
                        TextField(value,set,Modifier.fillMaxWidth(),label={ Text(title) },singleLine=true,colors=fieldColors(),
                            shape=RoundedCornerShape(16.dp),trailingIcon={TextButton({set(insert(value))}){Text("插入 /")}})
                    }
                    part("原文",draft.original) { if(it.text!=draft.original.text)draft.originalDirty=true;draft.original=it }
                    part("假名",draft.kana) { draft.kana=it }
                    part("罗马音",draft.roman) { draft.roman=it }
                    Hint("在换气处插入 /，三栏分段一致时自动对齐。清空原文会保留这一句的时间。")
                }
                2 -> Notes(s,draft)
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom=12.dp),Arrangement.SpaceBetween,Alignment.CenterVertically) {
            TextButton({restoring=true},enabled=!saving) { Text("恢复原句（保留笔记）") }
            Primary("保存本句",enabled=!saving) { save(false) }
        }
    }
}

@Composable private fun Words(s: Studio,draft: Draft,dictionary: (String)->Unit) {
    val editor=draft.editor
    val revision=draft.revision
    val parts=remember(editor,revision) { editor.parts }
    val selected=editor.selected
    val part=parts[selected]
    fun origin(i: Int,item: Part): Token? {
        fun Line.layer()=if(editor.system=="jyutping") cantoneseTokens.orEmpty() else tokens
        return draft.line.layer().getOrNull(i)?.takeIf { it.text==item.text }
            ?: item.origin?.let { (draft.line.editSource ?: draft.line).layer().getOrNull(it) }?.takeIf { it.text==item.text }
    }
    val token=origin(selected,part)
    var field by remember(selected) { mutableStateOf(TextFieldValue(part.text,TextRange(part.text.length))) }
    val text=if(field.text==part.text)field else TextFieldValue(part.text,TextRange(part.text.length))
    val list=rememberLazyListState()
    LaunchedEffect(selected) { list.animateScrollToItem((selected-1).coerceAtLeast(0)) }
    val cursor=text.text.codePointCount(0,text.selection.start)
    val cuts=editor.fields().cuts
    val positions=parts.runningFold(0) { a,b->a+b.text.sizeCp }
    fun change(work: WordEditor.()->Unit) {
        try { draft.change(work);s.haptic() }
        catch(_: IllegalArgumentException) { s.notice("请先把光标移到两个字之间") }
    }
    Row(Modifier.fillMaxWidth(),Arrangement.SpaceBetween,Alignment.CenterVertically) {
        Chip(if(editor.system=="jyutping")"粤英 · 切换日英" else "日英 · 切换粤英",icon=Icons.Rounded.SwapHoriz) { change { switchSystem() } }
        TextButton({change { undo() }},enabled=editor.canUndo,
            colors=ButtonDefaults.textButtonColors(disabledContentColor=ink.muted)) {
            Icon(Icons.AutoMirrored.Rounded.Undo,null,Modifier.size(18.dp))
            Spacer(Modifier.width(5.dp))
            Text("撤销结构")
        }
    }
    LazyRow(state=list,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        itemsIndexed(parts) { i,item ->
            val origin=origin(i,item)
            val label=item.text.glyphs().mapIndexed { n,c->(if(positions[i]+n in cuts)" / " else "")+c }.joinToString("")
            Column(Modifier.widthIn(min=59.dp,max=190.dp).clip(RoundedCornerShape(15.dp))
                .background(if(i==selected)ink.wash else ink.sheet).clickable { editor.select(i); draft.revision++ }
                .padding(horizontal=13.dp,vertical=11.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Label(item.reading ?: origin?.reading.orEmpty(),color=ink.muted,size=12)
                Label(if(label.isEmpty())"新词" else if(label.isBlank())"空格" else label,color=if(i==selected)ink.accent else ink.text,size=20,bold=i==selected)
            }
        }
    }
    TextField(text,{
        if(it.text!=part.text)draft.change { setText(it.text) }
        field=it
    },Modifier.fillMaxWidth(),singleLine=true,colors=fieldColors(),shape=RoundedCornerShape(16.dp),label={Text("文字 · 移动光标可拆词")})
    Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(10.dp)) {
        Field(if(editor.system=="jyutping" && token?.language!="en")"粤拼（含声调 1–6）" else "读音",part.reading ?: token?.reading.orEmpty(),Modifier.weight(1f)) { draft.change { setReading(it,part.roman) } }
        if(editor.system!="jyutping" && token?.language!="en") Field("罗马音",part.roman ?: token?.romaji.orEmpty(),Modifier.weight(1f)) { draft.change { setReading(part.reading,it) } }
    }
    val candidates=token?.readingCandidates.orEmpty().distinctBy { it.reading }
    Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(12.dp),Alignment.CenterVertically) {
        if(candidates.isNotEmpty()) {
            Hint("候选读音")
            Box(Modifier.weight(1f)) {
                Strip {
                    candidates.forEach { c ->
                        Chip(c.label(),c.reading==(part.reading ?: token?.reading)) { draft.change { setReading(c.reading,part.roman) } }
                    }
                }
            }
        }
        if(editor.system!="jyutping" && token?.language!="en" && part.text.isNotBlank()) TextButton({ dictionary(part.text) }) {
            Icon(Icons.AutoMirrored.Rounded.MenuBook,null,Modifier.size(18.dp))
            Spacer(Modifier.width(5.dp))
            Text("查字回填")
        }
    }
    HorizontalDivider(color=ink.rule)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Chip("拆词",icon=Icons.Rounded.ContentCut) { change { split(cursor) } }
        Chip("合并后词",icon=Icons.Rounded.Merge) {
            if(selected<parts.lastIndex)change { merge() } else s.notice("已经是最后一个词")
        }
        Chip("词前换气",positions[selected] in cuts) { change { toggleCut() } }
        Chip("光标处换气",positions[selected]+cursor in cuts) { change { toggleCut(cursor) } }
        Chip("加词",icon=Icons.Rounded.Add) { change { add() } }
        Chip("删词",icon=Icons.Rounded.Remove) { change { remove() } }
    }
}
@Composable private fun Notes(s: Studio,draft: Draft) {
    Hint("${draft.notes.size} / 16 条 · 每条最多 80 字，点已有标签修改")
    Field("笔记标签",draft.tag) { if(it.sizeCp<=80)draft.tag=it }
    TextButton({
        try { draft.applyTag() } catch(_: IllegalArgumentException) { s.notice("每句最多 16 个标签") }
    },enabled=draft.tag.isNotBlank()) { Text(if(draft.editing<0)"添加标签" else "更新标签") }
    draft.notes.forEachIndexed { i,note ->
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(note,Modifier.weight(1f).clickable { draft.tag=note;draft.editing=i }.padding(10.dp))
            Glyph(Icons.Rounded.DeleteOutline,"删除标签") {
                draft.notes=draft.notes-note
                draft.editing=-1;draft.tag=""
            }
        }
    }
}
