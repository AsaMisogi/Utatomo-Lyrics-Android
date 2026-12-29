package `fun`.asogi.utatomo.core.language

import `fun`.asogi.utatomo.core.model.*
import java.text.Normalizer

internal val han = Regex("[㐀-鿿々]")
internal val kana = Regex("[ぁ-ゖァ-ヶｦ-ﾝ]")
internal val particles = mapOf("は" to "わ", "へ" to "え", "を" to "お")
private val chunks = Regex("[㐀-鿿々]+|[^㐀-鿿々]+")
private val sokuon = Regex("[っッｯ]+")
private val sounds = Regex("[ぁ-ゖー]+")
private val syllables = buildMap<String,String> {
    val rows = listOf(
        "a i u e o" to "あいうえお", "ka ki ku ke ko" to "かきくけこ",
        "sa shi su se so" to "さしすせそ", "ta chi tsu te to" to "たちつてと",
        "na ni nu ne no" to "なにぬねの", "ha hi fu he ho" to "はひふへほ",
        "ma mi mu me mo" to "まみむめも", "ya yu yo" to "やゆよ",
        "ra ri ru re ro" to "らりるれろ", "wa wi we wo" to "わゐゑを",
        "ga gi gu ge go" to "がぎぐげご", "za ji zu ze zo" to "ざじずぜぞ",
        "da di du de do" to "だぢづでど", "ba bi bu be bo" to "ばびぶべぼ",
        "pa pi pu pe po" to "ぱぴぷぺぽ",
    )
    for ((keys, chars) in rows) keys.split(" ").zip(chars.toList()).forEach { (k,c) -> put(k,c.toString()) }
    putAll("va vi vu ve vo".split(" ").zip("ゔぁ ゔぃ ゔ ゔぇ ゔぉ".split(" ")))
    for ((stem,c) in "ky gy sh sy ch ty j jy zy ny hy by py my ry".split(" ").zip("きぎししちちじじじにひびぴみり".toList()))
        for ((v,small) in "auo".zip("ゃゅょ")) put(stem+v, c.toString()+small)
    putAll("si ti tu hu zi she che je fa fi fe fo tsa tsi tse tso".split(" ")
        .zip("し ち つ ふ じ しぇ ちぇ じぇ ふぁ ふぃ ふぇ ふぉ つぁ つぃ つぇ つぉ".split(" ")))
}
private val hepburn = buildMap {
    // 桌面正向 Hepburn 与反解表不是简单互逆；例如 she 可反解，但「しぇ」读作 shie。
    for ((k,v) in syllables) if (k !in setOf("she","je","tsa","tsi","tse","tso")) putIfAbsent(v,k)
    putAll(mapOf("ん" to "n", "ぢ" to "ji", "づ" to "zu", "ゐ" to "i", "ゑ" to "e",
        "ゃ" to "ya", "ゅ" to "yu", "ょ" to "yo", "ゎ" to "wa", "ゕ" to "ka", "ゖ" to "ke",
        "ぢゃ" to "ja", "ぢゅ" to "ju", "ぢょ" to "jo", "でぃ" to "di"))
    "ぁぃぅぇぉ".zip("aiueo").forEach { (k,v) -> put(k.toString(),v.toString()) }
}
private val vowels = syllables.entries.associate { (roma, key) ->
    key.last() to "あいうえお"["aiueo".indexOf(roma.last())]
}
fun hira(text: String): String = buildString {
    for (c in Normalizer.normalize(text, Normalizer.Form.NFKC)) append(if (c in 'ァ'..'ヶ') c-96 else c)
}

fun readingKana(input: String): String {
    var text = hira(input).lowercase().replace('’','\'')
    "āīūēōâîûêô".forEachIndexed { i,c -> text = text.replace(c.toString(), listOf("aa","ii","uu","ee","ou")[i%5]) }
    return buildString {
        // 分块保留 n a 与 na 的区别。不可识别的英文、数字或乱码会使整条参考失效。
        for (m in Regex("[a-z']+|[ぁ-ゖー]+|[^a-zぁ-ゖー']+").findAll(text)) {
            val value = m.value
            if (sounds.matches(value)) { append(value); continue }
            if (value.none { it in 'a'..'z' }) {
                if (value.any { it.isLetterOrDigit() || it == '�' }) return ""
                continue
            }
            var i = 0
            while (i < value.length) {
                val c = value[i]
                val next = value.getOrNull(i+1)
                when {
                    value.startsWith("n'",i) || (value.length-i == 2 && value.startsWith("nn",i)) -> {
                        append('ん'); i += 2
                    }
                    c == 'n' && (next == null || next !in "aiueoy") -> { append('ん'); i++ }
                    value.startsWith("tch",i) || (c == next && c !in "aeioun") -> { append('っ'); i++ }
                    else -> {
                        val key = (minOf(3,value.length-i) downTo 1).map { value.substring(i,i+it) }
                            .firstOrNull { it in syllables } ?: return ""
                        append(syllables.getValue(key)); i += key.length
                    }
                }
            }
        }
    }
}

fun phonetic(text: String): String = buildString {
    for (c in hira(text)) append(if (c == 'ー' && isNotEmpty()) vowels[last()] ?: c else c)
}.replace('ぢ','じ').replace('づ','ず')

fun romanize(input: String): String = buildString {
    val text = hira(input)
    var pending = false
    var i = 0
    while (i < text.length) {
        val c = text[i++]
        if (c == 'っ') { pending = true; continue }
        if (c == 'ー') { append(if (isNotEmpty() && !pending) last() else '-'); pending = false; continue }
        val pair = if (i < text.length) hepburn[text.substring(i-1,i+1)] else null
        if (pair != null) i++
        val note = pair ?: hepburn[c.toString()] ?: c.toString()
        if (pending && kana.matches(c.toString())) {
            if (note.startsWith("ch")) append('t') else if (note.first() in "bdfghjkprstvz") append(note.first())
        }
        pending = false
        append(note)
        if (c == 'ん' && i < text.length && text[i] in "あいうえお") append('\'')
    }
}

fun applyRomaji(tokens: List<Token>): List<Token> {
    var carry = ""
    return tokens.map { t ->
        if (t.language != "ja") { carry = ""; return@map t.copy(romaji = "") }
        val candidates = t.readingCandidates.map {
            if (kana.containsMatchIn(it.reading)) it.copy(romaji = romanize(carry+it.reading)) else it
        }
        val sound = t.reading.ifEmpty {
            if (!han.containsMatchIn(t.text) && kana.containsMatchIn(t.text)) t.kanaPronunciation.ifEmpty { t.text } else ""
        }
        val roman = t.manualRomaji.ifEmpty { if (sound.isEmpty()) "" else romanize(carry+sound) }
        carry = if (t.manualRomaji.isEmpty() && sokuon.matches(sound.takeLast(1))) "っ" else ""
        t.copy(romaji = roman, readingCandidates = candidates)
    }
}

fun tokenNote(t: Token, roman: Boolean, fallback: String = ""): String {
    if (roman && t.romaji.isNotEmpty()) return t.romaji
    if (roman && t.language == "ja" && sokuon.matches(t.reading.ifEmpty { t.text })) return ""
    return t.reading.ifEmpty { fallback }
}

fun rubyParts(text: String, reading: String): List<Ruby> {
    val parts = chunks.findAll(text).map { it.value }.toList()
    val sound = hira(reading)
    val whole = listOf(Ruby(text, reading))
    if (!han.containsMatchIn(text) && hira(text) == sound) return listOf(Ruby(text,""))
    if (parts.size <= 1 || sound.isEmpty() || !han.containsMatchIn(text)) return whole
    // 每组汉字至少占一拍。左右两次扫描若无法得到同一组假名边界，就不擅自拆读。
    fun anchors(pieces: List<String>, s: String): List<Pair<Int,Int>>? {
        var cursor = 0
        val result = mutableListOf<Pair<Int,Int>>()
        for ((i,p) in pieces.withIndex()) {
            if (han.containsMatchIn(p)) { cursor++; continue }
            val literal = hira(p)
            val start = when (i) {
                0 -> if (s.startsWith(literal)) 0 else -1
                pieces.lastIndex -> if (s.endsWith(literal)) s.length-literal.length else -1
                else -> s.indexOf(literal,cursor)
            }
            if (start < cursor) return null
            cursor = start+literal.length
            result += start to cursor
        }
        return result.takeIf { cursor <= s.length }
    }
    val early = anchors(parts,sound) ?: return whole
    val late = anchors(parts.asReversed().map { it.reversed() },sound.reversed()) ?: return whole
    if (early != late.asReversed().map { (a,b) -> sound.length-b to sound.length-a }) return whole
    var start = 0
    var i = 0
    return parts.map {
        if (han.containsMatchIn(it)) Ruby(it, sound.substring(start,early.getOrNull(i)?.first ?: sound.length))
        else { start = early[i++].second; Ruby(it,"") }
    }
}
