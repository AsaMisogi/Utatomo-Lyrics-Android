package `fun`.asogi.utatomo.core.export

import `fun`.asogi.utatomo.core.language.tokenNote
import `fun`.asogi.utatomo.core.model.*
import com.google.gson.GsonBuilder
import java.util.Locale

data class Score(val lines: List<Line>, val title: String, val artist: String, val duration: Long)
data class Options(
    val format: String, val first: Int = 1, val last: Int? = null, val reading: String = "both",
    val segments: Boolean = true, val translation: Boolean = true, val notes: Boolean = false,
)
data class Export(val extension: String, val stem: String, val bytes: ByteArray)

fun captureScore(lines: List<Line>, title: String, artist: String = "", duration: Long = 0): Score {
    require(lines.isNotEmpty()) { "请先打开一份歌词" }
    val copy = lines.map { l ->
        val tokens = l.displayTokens.map { Token(it.text,it.reading,it.language,romaji = it.romaji) }
        val e = l.segments
        Line(l.text,l.start,l.end,l.words.toList(),l.timing,l.translation,tokens = tokens,
            segments = Edit(e.original,e.kana,e.roman,notes = e.notes?.toList()))
    }
    return Score(copy,title.ifEmpty { "练唱谱" },artist,duration)
}

internal data class Row(val line: Line, val text: String, val sounds: List<String>, val translation: String,
                        val notes: String, val json: Map<String,Any?>) {
    fun layers() = (listOf(text)+sounds+listOf(translation,notes).filter { it.isNotEmpty() })
}

private fun Char.asciiWord() = code < 128 && isLetterOrDigit()
private fun project(line: Line, o: Options): Row {
    val e = line.segments
    val data = linkedMapOf("text" to line.text, "start" to line.start, "end" to line.end, "timing" to line.timing,
        "words" to line.words.map { mapOf("start" to it.start,"end" to it.end,"text" to it.text) })
    val marked = e.original.takeIf { o.segments && it.isNotEmpty() }?.also { data["segmentedText"] = it }
    val translation = line.translation.takeIf { o.translation && it.isNotEmpty() }?.also { data["translation"] = it }
    val tags = e.notes?.takeIf { o.notes && it.isNotEmpty() }?.also { data["notes"] = it }
    val sounds = linkedMapOf<String,String>()
    val auto = mutableListOf<String>()
    val tokens = line.displayTokens
    for (mode in listOf("kana","roman").filter { o.reading in listOf("both",it) }) {
        val roman = mode == "roman"
        val manual = if (roman) e.roman else e.kana
        if (manual.isNotEmpty()) {
            sounds[mode] = if (o.segments) manual else manual.replace("/","")
            continue
        }
        auto += mode
        if (tokens.none { tokenNote(it,roman).isNotEmpty() }) continue
        sounds[mode] = buildString {
            for (token in tokens) {
                val part = tokenNote(token,roman,token.text)
                if (isNotEmpty() && part.isNotEmpty() && last().asciiWord() && part.first().asciiWord()) append(' ')
                append(part)
            }
        }
    }
    if (sounds.isNotEmpty()) {
        data["readings"] = sounds
        // 整句手写的读音无法定位到单词，不能把自动读音冒充手写的逐词映射。
        if (auto.isNotEmpty()) data["tokens"] = tokens.map { t -> buildMap {
            put("text",t.text)
            for (m in auto) put(if (m == "roman") "roman" else "reading",tokenNote(t,m == "roman"))
        } }
    }
    return Row(line,marked ?: line.text,sounds.values.distinct(),translation.orEmpty(),
        tags?.joinToString(" · ",prefix = "笔记：").orEmpty(),data)
}

private fun stamp(ms: Long, fmt: String): String {
    val seconds = ms/1000
    val minutes = seconds/60
    if (fmt == "lrc") return String.format(Locale.ROOT,"[%02d:%02d.%03d]",minutes,seconds%60,ms%1000)
    return String.format(Locale.ROOT,"%02d:%02d:%02d%s%03d",minutes/60,minutes%60,seconds%60,
        if (fmt == "srt") "," else ".",ms%1000)
}

private fun html(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
private fun markdown(s: String) = buildString {
    for (c in html(s)) {
        if (c in "\\\u0060*_{}[]()#+.!|~>-") append('\\')
        append(c)
    }
}
private fun stem(title: String, first: Int, last: Int, total: Int): String {
    var name = title.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"),"_").trim(' ','.').ifEmpty { "歌词" }
    if (name.sizeCp > 80) name = name.sliceCp(0,80)
    if (Regex("(?i)^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\.|$)").containsMatchIn(name)) name = "_"+name
    return name+if (first == 1 && last == total) " - 练唱谱" else " - 第"+first+"至"+last+"句"
}

fun buildExport(score: Score, options: Options, painter: PagePainter? = null): Export {
    val first = options.first
    val last = options.last ?: score.lines.size
    require(first in 1..last && last <= score.lines.size) { "请选择有效的起止句" }
    require(options.reading in setOf("none","kana","roman","both")) { "请选择有效的注音" }
    val rows = score.lines.subList(first-1,last).map { project(it,options) }
    val fmt = options.format
    if (fmt in setOf("lrc","srt","vtt")) require(rows.all { it.line.start != null }) { "所选歌词没有时间标签" }
    val name = stem(score.title,first,last,score.lines.size)
    val result = when (fmt) {
        "json" -> GsonBuilder().serializeNulls().disableHtmlEscaping().setPrettyPrinting().create().toJson(
            linkedMapOf("schema" to "utatomo.score/1","title" to score.title,"artist" to score.artist,
                "firstLine" to first,"lastLine" to last,"lines" to rows.map { it.json }))
        "png" -> return renderImages(score,rows,name,requireNotNull(painter) { "需要图像绘制器" })
        "lrc" -> rows.joinToString("\n") { stamp(it.line.start!!,fmt)+it.layers().joinToString("　｜　").trimEnd() }
        "srt","vtt" -> {
            val cues = mutableListOf<String>()
            for ((i,row) in rows.withIndex()) {
                val layers = row.layers().filter { it.isNotBlank() }.map(::html)
                if (layers.isEmpty()) continue
                val start = row.line.start!!
                // 节选末句也从完整时间轴获取下一句，避免把最后一帧无限延长。
                val end = listOfNotNull(row.line.end,score.lines.getOrNull(first+i)?.start,score.duration)
                    .firstOrNull { it > start } ?: start+3000
                cues += (listOf((cues.size+1).toString(),stamp(start,fmt)+" --> "+stamp(end,fmt))+layers).joinToString("\n")
            }
            require(cues.isNotEmpty()) { "所选范围只有间奏" }
            (if (fmt == "vtt") "WEBVTT\n\n" else "")+cues.joinToString("\n\n")
        }
        "md" -> "# "+markdown(score.title)+"\n\n"+rows.joinToString("\n\n") { it.layers().joinToString("  \n",transform = ::markdown) }
        "txt" -> rows.joinToString("\n\n") { it.layers().joinToString("\n") }
        else -> throw IllegalArgumentException("请选择有效的导出格式")
    }
    return Export(fmt,name,(result+"\n").toByteArray())
}
