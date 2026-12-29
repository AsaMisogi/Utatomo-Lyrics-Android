package `fun`.asogi.utatomo.ui.score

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
import android.net.Uri
import `fun`.asogi.utatomo.core.editing.WordEditor
import `fun`.asogi.utatomo.data.storage.Display
import `fun`.asogi.utatomo.media.coordinator.Playback

@Composable fun ContextSheet(s: Studio,p: Playback,d: Display,dest: Panel) {
    val i=s.line
    val line=p.lines.getOrNull(i)?.visible(d) ?: return
    if(dest==Panel.LineMenu) {
        Label(line.text.ifBlank { "间奏" },size=22,bold=true)
        Cell("逐词 / 整句编辑",icon=Icons.Rounded.Edit) { s.edit(i) }
        Cell("笔记标签",icon=Icons.AutoMirrored.Rounded.StickyNote2) { s.edit(i,2) }
        Cell("复制原文",icon=Icons.Rounded.ContentCopy) { s.copy(line.text);s.close() }
        if(line.start==null) Cell("切到本句",icon=Icons.Rounded.MyLocation) { s.player.pointLine(i);s.close() }
        else {
            Cell("从本句播放",icon=Icons.Rounded.PlayArrow) { s.player.pointLine(i,true);s.close() }
            Cell("循环本句",icon=Icons.Rounded.RepeatOne) { s.repeat(i,false);s.close() }
        }
        return
    }
    val t=line.displayTokens.getOrNull(s.word) ?: return
    var reading by remember { mutableStateOf(t.reading) }
    var saving by remember { mutableStateOf(false) }
    Label(t.text,size=28,bold=true)
    Hint(listOf(t.reading,t.romaji,t.pos,t.source).filter(String::isNotEmpty).joinToString("  ·  "))
    val entry=p.dictionary?.entries?.firstOrNull()
    if(entry!=null) Hint(entry.gloss.ifBlank { entry.readings.take(3).joinToString("；") { it.first+" · "+it.second } })
    p.online?.let {
        Sub("有道词典 · 中文释义")
        it.meanings.take(6).forEach { meaning ->Text(meaning) }
    }
    Strip {
        Chip("离线字典",icon=Icons.AutoMirrored.Rounded.MenuBook) { s.query=t.text;s.open(Panel.Dictionary) }
        if(t.language=="ja" || t.language=="en") Chip("有道查词",icon=Icons.AutoMirrored.Rounded.OpenInNew) {
            val lang=if(t.language=="en") "en" else "ja"
            s.visit(p.online?.link ?: "https://www.youdao.com/result?word="+Uri.encode(t.text)+"&lang="+lang)
        }
    }
    Sub(if(t.readingConflict)"读音有分歧 · 选一种唱法" else "本句读音")
    Strip { t.readingCandidates.distinctBy { it.reading }.forEach { candidate ->
        Chip(candidate.label(),reading==candidate.reading) { reading=candidate.reading }
    } }
    Field(if(t.language=="zh") "粤拼（含声调 1–6）" else "读音",reading) { reading=it }
    Row(Modifier.fillMaxWidth(),Arrangement.SpaceBetween) {
        TextButton({s.edit(i,0,s.word)}) { Text("逐词编辑") }
        Primary("保存读音",enabled=!saving) {
            val editor=WordEditor(line)
            editor.select(s.word)
            editor.setReading(reading,editor.parts[s.word].roman)
            saving=true
            s.player.edit(i,editor.fields()) { ok->
                saving=false
                if(ok) { s.haptic();s.close() }
            }
        }
    }
}
