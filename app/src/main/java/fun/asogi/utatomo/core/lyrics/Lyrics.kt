package `fun`.asogi.utatomo.core.lyrics

import `fun`.asogi.utatomo.core.model.*
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import kotlin.math.abs
import kotlin.math.roundToInt

private const val LRC = """\[(\d{1,6}):([0-5]?\d)(?:[.:](\d{1,3}))?]"""
private const val YRC = """\[(\d{1,10}),(\d{1,10})]"""
private val stamp = Regex(LRC)
private val marker = Regex("""<(\d{1,6}):([0-5]?\d)(?:\.(\d{1,3}))?>""")
private val yrc = Regex("$YRC(.*)")
private val timeTag = Regex("$LRC|$YRC")
private const val WORD = """\((\d{1,10}),(\d{1,10}),\d+\)"""
private val syllable = Regex("$WORD([^()]*)")
private val timing = Regex("$LRC|$YRC|$WORD|" + marker.pattern)
private val inline = Regex("""([㐀-鿿々]+)[(（]([ぁ-ゖァ-ヶー]+)[)）]""")
private val offsetTag = Regex("""(?i)\[offset:\s*(-?\d{1,10})]""")
private val meta = Regex("""^\[[\p{L}\p{N}_]+:""")
private val strictJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

internal fun lyricObject(raw: String): JsonObject? = try {
    strictJson.fromJson(raw,JsonObject::class.java)
} catch (_: JsonParseException) { null }

private val jsonFragment = Regex("""^\s*(?:[{}]|\]\s*[,}]|\[\s*["{\[])|\}\s*\]|["\\]\s*[\w.-]+\\?"\s*:""")
private val escapedOrLink = Regex("""(?i)(?:https?|orpheus):\\?/|\\[nr"]""")
internal fun looksLikeMetadata(text: String) = '\u0000' in text ||
    jsonFragment.containsMatchIn(text) || escapedOrLink.containsMatchIn(text)
internal fun hasLyricTime(text: String) = timeTag.containsMatchIn(text)

private data class Credit(val time: Long?,val text: String)
private fun creditRow(raw: String): Credit? {
    val obj=lyricObject(raw) ?: return null
    val parts=obj["c"]?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
    val name=parts.joinToString("") { part ->
        part.takeIf { it.isJsonObject }?.asJsonObject?.get("tx")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
    }.trim()
    if (name.isBlank() || looksLikeMetadata(name) || '\n' in name || '\r' in name || hasLyricTime(name)) return null
    val time=obj["t"]?.takeIf { it.isJsonPrimitive }?.asString?.toLongOrNull()?.takeIf { it in 0..9999999999L }
    return Credit(time,name)
}

// 厂商可能省去换行：[00:01]甲[00:02]乙 是两句，[00:01][00:02]甲 是重复唱同一句。
private fun splitTimedRow(raw: String): List<String> {
    val rows=mutableListOf<String>()
    var start=0
    var end=0
    for (tag in timeTag.findAll(raw)) {
        if (end!=0 && raw.substring(end,tag.range.first).isNotBlank()) {
            rows+=raw.substring(start,tag.range.first).trim()
            start=tag.range.first
        }
        end=tag.range.last+1
    }
    rows+=raw.substring(start).trim()
    return rows
}

// 只允许完整的署名对象贡献 tx。内嵌稿宁可整份放弃；文件和在线多轨则逐行隔离坏数据。
internal fun cleanLyricRows(text: String,embedded: Boolean=false,keepCredits: Boolean=true): List<String>? {
    val rows=mutableListOf<String>()
    val credits=mutableMapOf<Int,Credit>()
    var tags=0
    var body=0
    var timedBody=0
    for (line in text.removePrefix("\uFEFF").lineSequence()) {
        val raw=line.trim()
        if (raw.isEmpty()) continue
        val credit=if (raw.startsWith('{')) creditRow(raw) else null
        if (credit!=null) {
            if (keepCredits) {
                credits[rows.size]=credit
                rows+=credit.text
            }
            continue
        }
        val timed=hasLyricTime(raw)
        if (looksLikeMetadata(raw)) {
            if (embedded) return null
            continue
        }
        if (!timed) {
            if (!meta.containsMatchIn(raw)) body++
            rows+=raw
            continue
        }
        for (row in splitTimedRow(raw)) {
            val words=timing.replace(row,"").trim()
            if (looksLikeMetadata(words)) {
                if (embedded) return null
                continue
            }
            if (words.isNotEmpty()) timedBody++
            tags+=timeTag.findAll(row).count()
            rows+=row
        }
    }
    if (embedded) {
        val count=if (tags>0) timedBody else body
        if (count==0 || (count+credits.size<2 && tags<2) || rows.size>3000) return null
    }
    // 纯文本中的 t 不能把整首切成时间轴模式。同刻已有唱词时，不能让署名抢占原文。
    if (tags>0 && credits.isNotEmpty()) {
        val sung=rows.mapNotNullTo(mutableSetOf()) { row ->
            stamp.find(row)?.ms() ?: yrc.matchEntire(row)?.groupValues?.get(1)?.toLong()
        }
        for ((index,credit) in credits) {
            val t=credit.time
            rows[index]=if (t==null || t in sung) "" else
                "[%02d:%02d.%03d]".format(java.util.Locale.ROOT,t/60000,t/1000%60,t%1000)+credit.text
        }
    }
    return rows
}

fun readText(raw: ByteArray): String {
    require(raw.size <= 4 * 1024 * 1024) { "歌词文件超过 4 MB" }
    val bom = raw.size >= 2 && raw[0].toInt() in -2..-1 && raw[0] != raw[1] && raw[1].toInt() in -2..-1
    // String(bytes, charset) 会静默替换坏字节，使 GB18030 永远无法回退。
    for (name in (if (bom) listOf("UTF-16") else emptyList()) + listOf("UTF-8", "GB18030")) {
        try {
            val text = Charset.forName(name).newDecoder().decode(ByteBuffer.wrap(raw)).toString()
            return if (name == "UTF-8") text.removePrefix("\uFEFF") else text
        } catch (_: CharacterCodingException) { continue }
    }
    throw IllegalArgumentException("无法识别歌词编码，请另存为 UTF-8")
}

private fun MatchResult.ms(): Long = groupValues[1].toLong() * 60000 +
    groupValues[2].toLong() * 1000 + groupValues[3].padEnd(3, '0').toInt()

private fun Line.extractHints(): Line {
    if (words.isNotEmpty()) return this // 不改动有逐字时间的坐标系
    val hints = mutableListOf<Hint>()
    var removed = 0
    val plain = inline.replace(text) {
        val (word, kana) = it.destructured
        hints += Hint(text.codePointCount(0, it.range.first) - removed, word, kana)
        removed += it.value.sizeCp - word.sizeCp
        word
    }
    return copy(text = plain, inlineReadings = hints)
}

fun parseLyrics(text: String): List<Line> = parseRows(cleanLyricRows(text).orEmpty())

private fun parseRows(rows: List<String>): List<Line> {
    val offset = rows.firstNotNullOfOrNull { offsetTag.find(it)?.groupValues?.get(1)?.toLong() } ?: 0L
    val lines = mutableListOf<Line>()
    for (raw in rows) {
        val header = yrc.matchEntire(raw)
        if (header != null) {
            val (ms, duration, body) = header.destructured
            val start = ms.toLong() + offset
            val words = syllable.findAll(body).map {
                val (time, length, word) = it.destructured
                val at = time.toLong() + offset
                Word(at, at + length.toLong(), word)
            }.toList()
            lines += Line(words.joinToString("") { it.text }.ifEmpty { body },
                start.coerceAtLeast(0), start + duration.toLong(), words)
            continue
        }
        if (!stamp.containsMatchIn(raw)) continue
        val body = stamp.replace(raw, "").trim()
        val markers = marker.findAll(body).toList()
        val words = markers.mapIndexedNotNull { i, m ->
            val next = markers.getOrNull(i+1)
            val fragment = body.substring(m.range.last+1, next?.range?.first ?: body.length)
            if (fragment.isEmpty()) null else Word(m.ms()+offset, next?.let { it.ms()+offset }, fragment)
        }
        val plain = marker.replace(body, "")
        for (m in stamp.findAll(raw)) lines += Line(plain, (m.ms()+offset).coerceAtLeast(0), words = words)
    }
    if (lines.isEmpty()) return rows.filter { it.isNotBlank() && !meta.containsMatchIn(it) }
        .map { Line(it.trim()).extractHints() }.toList()

    // 先合并同刻双语，再取相邻行作结束时间；空标签本身就是间奏的时间锚。
    val merged = lines.sortedBy { it.start }.groupBy { it.start }.values.map { group ->
        val first = group.first()
        first.copy(translation = group.map { it.text }.filter { it.isNotEmpty() && it != first.text }
            .joinToString(" / ")).extractHints()
    }
    return merged.mapIndexed { i, line ->
        val end = line.end ?: merged.getOrNull(i+1)?.start
        line.copy(end = end, words = line.words.map { if (it.end == null) it.copy(end = end) else it })
    }
}

fun activeLine(lines: List<Line>, position: Long): Int {
    if (lines.firstOrNull()?.start == null) return -1
    val hit = lines.binarySearchBy(position) { it.start }
    return if (hit >= 0) hit else -hit-2
}

fun alignTranslation(lines: List<Line>, text: String, tolerance: Long = 700): List<Line> {
    val translations = parseRows(cleanLyricRows(text,keepCredits=false).orEmpty())
    val timed = lines.indices.filter { lines[it].start != null }
    if (timed.isEmpty()) {
        var i=0
        return lines.map { line ->
            if (credit.containsMatchIn(line.text) && translations.getOrNull(i)?.let { credit.containsMatchIn(it.text) }!=true)
                line
            else translations.getOrNull(i++)?.let { line.copy(translation = it.text) } ?: line
        }
    }
    val result = lines.toMutableList()
    for (t in translations) {
        val at = t.start ?: continue
        val i = timed.binarySearchBy(at) { lines[it].start }.let { if (it < 0) -it-1 else it }
        val closest = listOfNotNull(timed.getOrNull(i-1), timed.getOrNull(i)).minBy { abs(lines[it].start!!-at) }
        if (abs(lines[closest].start!!-at) <= tolerance) result[closest] = lines[closest].copy(translation = t.text)
    }
    return result
}

fun alignPronunciation(lines: List<Line>, text: String, tolerance: Long = 350): List<Line> {
    // 消耗掉已配对的行；等距歧义时，两侧候选都留给后续行。
    val available = java.util.TreeMap<Long, String>()
    parseRows(cleanLyricRows(text,keepCredits=false).orEmpty()).forEach {
        if (it.start != null && it.text.isNotBlank()) available[it.start] = it.text
    }
    return lines.map { line ->
        val at = line.start ?: return@map line
        if (line.text.isBlank()) return@map line
        val candidates = listOfNotNull(available.floorKey(at), available.higherKey(at)).sortedBy { abs(it-at) }
        val key = candidates.firstOrNull() ?: return@map line
        if (abs(key-at) > tolerance || candidates.getOrNull(1)?.let { abs(it-at) } == abs(key-at)) line
        else line.copy(pronunciation = available.remove(key)!!)
    }
}

data class SungRange(val start: Int, val end: Double)

// 桌面窗口用码点；网页按 UTF-16 遍历 DOM，结束时间为 0 时也不作空值处理。
fun sungRanges(line: Line, position: Long, end: Long, web: Boolean = false): List<SungRange> {
    val start = line.start ?: return emptyList()
    fun length(text: String) = if (web) text.length else text.sizeCp
    fun fraction(a: Long, b: Long) = ((position-a).toDouble() / maxOf(1L, b-a)).coerceIn(0.0, 1.0)
    if (line.timing != "word" || line.words.isEmpty())
        return listOf(SungRange(0, if (web && end <= start) 0.0 else length(line.text)*fraction(start, end)))
    var cursor = 0
    return line.words.map { word ->
        val n = length(word.text)
        val stop = word.end?.takeIf { web || it != 0L } ?: end
        SungRange(cursor, cursor+n*fraction(word.start, stop)).also { cursor += n }
    }
}

fun fillPercent(ranges: List<SungRange>, start: Int, stop: Int): Double {
    val length = ranges.sumOf { (minOf(stop.toDouble(), it.end)-maxOf(start, it.start)).coerceAtLeast(0.0) }
    return ((length / maxOf(1, stop-start)).coerceIn(0.0, 1.0)*200).roundToInt()/2.0
}
