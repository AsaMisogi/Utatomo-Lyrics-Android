package `fun`.asogi.utatomo.ui.export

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
import android.content.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.core.content.FileProvider
import `fun`.asogi.utatomo.core.export.*
import `fun`.asogi.utatomo.data.AndroidPainter
import `fun`.asogi.utatomo.data.storage.Display
import `fun`.asogi.utatomo.media.coordinator.Playback
import java.io.File

private val formats=linkedMapOf("lrc" to "LRC","srt" to "SRT","vtt" to "WebVTT","md" to "Markdown",
    "txt" to "TXT","json" to "JSON","png" to "PNG 长图")
private fun mime(ext: String)=when(ext) {
    "png"->"image/png";"zip"->"application/zip";"json"->"application/json"
    "vtt"->"text/vtt";"md"->"text/markdown";"srt"->"application/x-subrip";else->"text/plain"
}
@Composable fun ExportScreen(s: Studio,p: Playback,d: Display) {
    val score=remember { captureScore(p.lines.map { it.visible(d) },p.track?.title.orEmpty(),p.track?.artist.orEmpty(),p.anchor.duration) }
    var options by remember { mutableStateOf(Options("lrc")) }
    var excerpt by remember { mutableStateOf(false) }
    var from by remember { mutableStateOf("1") }
    var to by remember { mutableStateOf(score.lines.size.toString()) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<File?>(null) }
    val create=rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val uri=result.data?.data
        val file=pending
        if(uri!=null && file!=null && result.resultCode==android.app.Activity.RESULT_OK) s.launch("保存失败，请检查手机空间") {
            withContext(Dispatchers.IO) {
                requireNotNull(s.app.contentResolver.openOutputStream(uri,"wt")).use { out -> file.inputStream().use { it.copyTo(out) } }
            }
            s.notice("练唱谱已保存")
        }
    }
    fun export(share: Boolean) {
        val o=if(excerpt)options.copy(first=from.toIntOrNull() ?: 0,last=to.toIntOrNull() ?: 0) else options
        busy=true
        s.launch("导出失败，请检查范围与格式") {
            try {
                val file=withContext(Dispatchers.IO) {
                    val out=buildExport(score,o,AndroidPainter())
                    val dir=File(s.app.cacheDir,"scores").apply { mkdirs() }
                    dir.listFiles()?.filter { it.lastModified()<System.currentTimeMillis()-86400000 }?.forEach { old ->
                        old.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
                        old.delete()
                    }
                    val batch=File(dir,java.util.UUID.randomUUID().toString()).apply { mkdirs() }
                    File(batch,out.stem+"."+out.extension).also { it.writeBytes(out.bytes) }
                }
                if(share) {
                    val uri=FileProvider.getUriForFile(s.activity,s.app.packageName+".exports",file)
                    val intent=Intent(Intent.ACTION_SEND).setType(mime(file.extension))
                        .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    // Android 的选择器在转交 EXTRA_STREAM 之前就会请求缩略图。
                    intent.clipData=ClipData.newRawUri(file.name,uri)
                    s.activity.startActivity(Intent.createChooser(intent,"分享练唱谱"))
                } else {
                    pending=file
                    create.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(mime(file.extension)).putExtra(Intent.EXTRA_TITLE,file.name))
                }
            } finally { busy=false }
        }
    }
    Screen("导出练唱谱",s::close) {
        Column(Modifier.weight(1f).paperScroll().padding(bottom=24.dp),Arrangement.spacedBy(9.dp)) {
            Block {
                Label(score.title,size=19,bold=true)
                Hint("导出当前谱面快照 · 共 ${score.lines.size} 句")
            }
            Sub("导出范围")
            Strip {
                Chip("整首",!excerpt) {excerpt=false}
                Chip("节选",excerpt) {excerpt=true}
            }
            if(excerpt) Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Field("起始句（含）",from,Modifier.weight(1f)) {from=it.filter(Char::isDigit).take(5)}
                Field("结束句（含）",to,Modifier.weight(1f)) {to=it.filter(Char::isDigit).take(5)}
            }
            Sub("文件格式")
            FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                formats.forEach { (key,label)->Chip(label,key==options.format){ options=options.copy(format=key) } }
            }
            if(options.format=="png")Hint("长图超过一页时会自动打包为 ZIP。")
            Sub("读音")
            Choice(mapOf("kana" to "假名","roman" to "罗马音","both" to "两者","none" to "无"),options.reading) {
                options=options.copy(reading=it)
            }
            Toggle("保留分段",options.segments) {options=options.copy(segments=it)}
            Toggle("附带译文",options.translation) {options=options.copy(translation=it)}
            Toggle("附带笔记",options.notes) {options=options.copy(notes=it)}
        }
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.padding(bottom=12.dp),Arrangement.spacedBy(12.dp),Alignment.CenterVertically) {
            OutlinedButton({export(true)},Modifier.weight(1f).height(48.dp),enabled=!busy) { Text("系统分享") }
            Primary("保存到手机",Modifier.weight(1f),enabled=!busy) { export(false) }
        }
    }
}
