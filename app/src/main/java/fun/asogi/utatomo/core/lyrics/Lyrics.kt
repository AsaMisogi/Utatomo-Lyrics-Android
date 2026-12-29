package `fun`.asogi.utatomo.core.lyrics

import `fun`.asogi.utatomo.core.model.*
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import kotlin.math.abs
import kotlin.math.roundToInt

private val stamp = Regex("""\[(\d+):(\d{1,2})(?:[.:](\d{1,3}))?]""")
private val marker = Regex("""<(\d+):(\d{1,2})(?:\.(\d{1,3}))?>""")
private val yrc = Regex("""\[(\d+),(\d+)](.*)""")
private val syllable = Regex("""\((\d+),(\d+),\d+\)([^()]*)""")
private val inline = Regex("""([㐀-鿿々]+)[(（]([ぁ-ゖァ-ヶー]+)[)）]""")
private val offsetTag = Regex("""(?i)\[offset:\s*(-?\d+)]""")
private val meta = Regex("""^\[[\p{L}\p{N}_]+:""")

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

fun parseLyrics(text: String): List<Line> {
    val offset = offsetTag.find(text)?.groupValues?.get(1)?.toLong() ?: 0L
    val lines = mutableListOf<Line>()
    for (raw in text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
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
    if (lines.isEmpty()) return text.lineSequence().filter { it.isNotBlank() && !meta.containsMatchIn(it) }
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
    val translations = parseLyrics(text)
    val timed = lines.indices.filter { lines[it].start != null }
    if (timed.isEmpty()) return lines.mapIndexed { i, line ->
        translations.getOrNull(i)?.let { line.copy(translation = it.text) } ?: line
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
    parseLyrics(text).forEach { if (it.start != null && it.text.isNotBlank()) available[it.start] = it.text }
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
