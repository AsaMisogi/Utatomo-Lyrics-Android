package `fun`.asogi.utatomo.core.language

import `fun`.asogi.utatomo.core.kanji.Dictionary
import `fun`.asogi.utatomo.core.model.*
import com.atilika.kuromoji.ipadic.Tokenizer
import com.google.gson.JsonParser

private const val SONG = "歌曲罗马音 / 假名参考"
private val english = Regex("[A-Za-z]+(?:['’][A-Za-z]+)*")
private val script = Regex("[ぁ-ヿ㐀-鿿ｦ-ﾝ]")
private val tokenizer by lazy { Tokenizer() }

data class Correction(val ids: Set<String>, val prefix: String, val start: Int, val text: String,
                      val reading: String, val source: String, val reference: String)
fun corrections(json: String) = JsonParser.parseString(json).asJsonArray.map { item ->
    val o = item.asJsonObject
    Correction(o["songIds"].asJsonArray.map { it.asString }.toSet(),o["linePrefix"].asString,
        o["tokenStart"].asInt,o["text"].asString,o["reading"].asString,o["source"].asString,o["reference"].asString)
}

private fun Token.key() = if (readingSystem == "jyutping") desktopKey(scope,lineKey,tokenStart,text,"jyutping")
    else desktopKey(scope,lineKey,tokenStart,text)

data class Overrides(val global: Map<String,String> = emptyMap(), val scoped: Map<String,String> = emptyMap())

class Annotator(private val cmu: CmuDict, private val yue: JyutpingTrie, private val dict: Dictionary,
                private val verified: List<Correction>, initial: Overrides = Overrides(),
                private val persist: (Overrides) -> Unit = {}) {
    var overrides = initial
        private set

    // 先提交新快照再发布到内存。写失败时继续使用旧读音，避免显示和重载结果不一致。
    fun correct(token: Token, value: String) {
        val reading = if (token.readingSystem == "jyutping") normalizeJyutping(value) else value.trim()
        fun Map<String,String>.updated(key: String) = if (reading.isEmpty()) this-key else this+(key to reading)
        val next = if (token.scope.isEmpty()) overrides.copy(global = overrides.global.updated(token.text))
            else overrides.copy(scoped = overrides.scoped.updated(token.key()))
        persist(next)
        overrides = next
    }

    private fun Token.global() = overrides.global[text]?.let { copy(reading = it,source = "用户校正") } ?: this
    private fun Token.scoped(): Token {
        if (scope.isEmpty()) return this
        val manual = overrides.scoped[key()] ?: return this
        return copy(beforeCorrection = Candidate(reading,source), reading = manual, source = "本句用户校正")
    }

    private fun englishToken(text: String): Token {
        val lemma = text.lowercase().replace('’','\'')
        val ipa = cmu.variants(lemma).firstOrNull()?.let(::toIpa).orEmpty()
        return Token(text,ipa,"en",if (ipa.isEmpty()) "未收录发音" else "CMU 美式宽式音标",lemma,"英语").global()
    }

    fun annotate(text: String): List<Token> = buildList {
        // 先按英文缩写切片，再对日文片段整段分词，避免把 I'll 拆成三段。
        fun other(s: String) {
            if (s.isEmpty()) return
            if (!script.containsMatchIn(s)) { add(Token(s)); return }
            for (word in tokenizer.tokenize(s)) {
                val surface = word.surface
                if (surface.isBlank()) { add(Token(surface)); continue }
                val pos = word.partOfSpeechLevel1
                val particle = if (pos == "助詞") particles[surface] ?: hira(word.pronunciation.orEmpty()) else ""
                val base = word.baseForm?.takeUnless { it == "*" } ?: surface
                val hasHan = han.containsMatchIn(surface)
                val known = word.reading?.takeUnless { it == "*" || it.isEmpty() }
                val reading = when {
                    !hasHan -> ""
                    known != null -> hira(known)
                    else -> dict.fallback(surface)
                }
                val source = if (hasHan && known == null) "EDRDG 常用读音回退" else "Kuromoji IPADIC"
                add(Token(surface,reading,"ja",source,base,pos,particle).global())
            }
        }
        var cursor = 0
        for (m in english.findAll(text)) {
            other(text.substring(cursor,m.range.first))
            add(englishToken(m.value))
            cursor = m.range.last+1
        }
        other(text.substring(cursor))
    }

    internal fun cantonese(text: String, scope: String = "", key: String = ""): List<Token> {
        val pairs = yue.getAll(text)
        val result = mutableListOf<Token>()
        var i = 0
        val latin = Regex("[A-Za-z'’]")
        while (i < pairs.size) {
            val start = i
            val readings = pairs[i].second
            val word = if (latin.matches(pairs[i].first)) buildString {
                while (i < pairs.size && latin.matches(pairs[i].first)) append(pairs[i++].first)
            } else pairs[i++].first
            val zh = han.containsMatchIn(word)
            val token = if (english.matches(word)) englishToken(word) else Token(word,readings.firstOrNull().orEmpty(),
                if (zh) "zh" else "",if (readings.isEmpty()) "未收录读音" else "ToJyutping 离线粤拼",word,"粤语读音")
            result += token.copy(scope = scope,lineKey = key,tokenStart = start,
                readingSystem = if (zh) "jyutping" else "default",
                readingCandidates = readings.map { Candidate(it,"粤拼候选") }).scoped()
        }
        return result
    }

    private fun authorTokens(line: Line): List<Token> {
        val tokens = annotate(line.text).toMutableList()
        for (hint in line.inlineReadings) {
            val a = hint.start
            val b = a+hint.text.sizeCp
            val bounds = tokens.runningFold(0) { sum,t -> sum+t.text.sizeCp }
            if (bounds.none { it in a+1 until b }) continue
            val left = bounds.indexOfFirst { it > a }-1
            val right = bounds.indexOfFirst { it >= b }
            val group = tokens[left].copy(text = hint.text,lemma = hint.text,language = "ja")
            tokens.subList(left,right).clear()
            tokens.addAll(left,annotate(line.text.sliceCp(bounds[left],a))+group+annotate(line.text.sliceCp(b,bounds[right])))
        }
        return tokens
    }

    private fun inline(line: Line, t: Token): String {
        val end = t.tokenStart+t.text.sizeCp
        var at = t.tokenStart
        val hints = line.inlineReadings.filter { it.start >= at && it.start+it.text.sizeCp <= end }
        if (hints.isEmpty()) return ""
        return buildString {
            for (h in hints) {
                val gap = line.text.sliceCp(at,h.start)
                if (han.containsMatchIn(gap)) return ""
                append(hira(gap)); append(hira(h.reading))
                at = h.start+h.text.sizeCp
            }
            val tail = line.text.sliceCp(at,end)
            if (han.containsMatchIn(tail)) return ""
            append(hira(tail))
        }
    }

    fun enrich(lines: List<Line>, scope: String = ""): List<Line> {
        val ja = lines.count { kana.containsMatchIn(it.text) }
        val zh = lines.count { han.containsMatchIn(it.text) && !kana.containsMatchIn(it.text) }
        val japanese = ja > 0 && ja >= zh
        return lines.map { line ->
            val tokens = authorTokens(line)
            val song = alignReading(tokens,line.pronunciation)
            val references = line.readingReferences.mapNotNull { ref ->
                alignReading(tokens,ref.pronunciation)?.let { it to ref.source }
            }
            val key = line.lineKey
            var cursor = 0
            val resolved = tokens.mapIndexed { i, raw ->
                var t = raw.copy(scope = scope,lineKey = key,tokenStart = cursor)
                val list = mutableListOf<Candidate>()
                if (raw.reading.isNotEmpty()) list += Candidate(raw.reading,raw.source)
                if (han.containsMatchIn(t.text)) {
                    if (song != null) {
                        t = t.copy(reading = song[i], source = SONG)
                        list += Candidate(song[i],SONG)
                    }
                    for ((alt,origin) in references) list += Candidate(alt[i],"其他歌词来源 "+origin)
                    val hint = inline(line,t)
                    if (hint.isNotEmpty()) {
                        t = t.copy(reading = hint,source = "原文括号注音")
                        list += Candidate(hint,t.source)
                    }
                }
                for (c in verified) if (scope.removePrefix("netease:") in c.ids && cursor == c.start &&
                    c.text == t.text && line.text.startsWith(c.prefix)) {
                    t = t.copy(reading = c.reading,source = c.source,readingReference = c.reference)
                    list += Candidate(c.reading,"已核对歌曲读音")
                }
                t = t.global().scoped()
                cursor += t.text.sizeCp
                t.copy(readingCandidates = list,
                    readingConflict = t.source == SONG && list.map { phonetic(it.reading) }.distinct().size > 1,
                    rubyParts = if (t.language == "ja" && t.reading.isNotEmpty()) rubyParts(t.text,t.reading) else emptyList())
            }
            // 只有用户明确填入的假名才可推翻中文判断；机器猜出的日语读音不算证据。
            val explicit = resolved.any { it.source in setOf("用户校正","本句用户校正") &&
                han.containsMatchIn(it.text) && kana.containsMatchIn(it.reading) }
            val chinese = han.containsMatchIn(line.text) && !kana.containsMatchIn(line.text) &&
                (!japanese || line.language == "zh") && line.inlineReadings.isEmpty() && !explicit
            line.copy(tokens = applyRomaji(resolved),readingSource = if (song == null) "dictionary" else "song",
                cantoneseTokens = if (chinese) cantonese(line.text,scope,key) else null)
        }
    }
}
