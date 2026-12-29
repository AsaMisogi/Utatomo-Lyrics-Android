package `fun`.asogi.utatomo.core.editing

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.language.*

private val newline = Regex("[\\r\\n\\u000b\\u000c\\u001c-\\u001e\\u0085\\u2028\\u2029]")

fun noteTags(values: List<String>): List<String> {
    val tags = values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    require(tags.size <= 16 && tags.all { it.sizeCp <= 80 && !newline.containsMatchIn(it) }) {
        "每句最多 16 个标签，每个标签最多 80 个字且不能换行"
    }
    return tags
}

fun segmentKey(scope: String, line: Line, index: Int) =
    desktopKey(scope,line.start,(line.editSource ?: line).text,if (line.start == null) index else null)

private fun marked(text: String, cuts: List<Int>): String = (listOf(0)+cuts+text.sizeCp)
    .zipWithNext().joinToString("/") { (a,b) -> text.sliceCp(a,b) }

fun editFields(line: Line, input: Edit): Edit {
    val source = line.editSource ?: line
    fun field(s: String) = s.trim().also {
        require(it.isEmpty() || (it.sizeCp <= 2000 && !newline.containsMatchIn(it) && it.split('/').none(String::isBlank))) {
            "斜线之间不能为空，每项最多 2000 字，不能换行"
        }
    }
    val original = if (input.parts != null || input.original.trim() == source.text) "" else field(input.original)
    val base = Edit(original,field(input.kana),field(input.roman),
        input.clearText && original.isEmpty() && source.text.isNotEmpty(),
        notes = noteTags(input.notes ?: line.segments.notes.orEmpty()).ifEmpty { null })
    val raw = input.parts ?: return base
    var system = input.readingSystem
    require(system in listOf("default","jyutping") && raw.size <= 2000)
    if (raw.any { kana.containsMatchIn(it.text) ||
            (han.containsMatchIn(it.text) && kana.containsMatchIn(it.reading.orEmpty())) }) system = "default"
    fun checked(value: String): String {
        require(!newline.containsMatchIn(value) && value.sizeCp <= 2000) { "每项最多 2000 字且不能换行" }
        return value
    }
    val parts = raw.map { p ->
        require(checked(p.text).isNotEmpty()) { "请填写或删除空词" }
        var sound = p.reading?.let { checked(it).trim() }
        if (system == "jyutping" && han.containsMatchIn(p.text) && !sound.isNullOrEmpty()) sound = normalizeJyutping(sound)
        p.copy(origin = p.origin?.takeIf { it in 0..1999 },reading = sound,roman = p.roman?.let { checked(it).trim() })
    }
    val text = checked(parts.joinToString("") { it.text })
    val cuts = input.cuts
    val length = text.sizeCp
    require(cuts.all { it in 1 until length } && cuts.zipWithNext().all { it.first < it.second }) { "请在两个字之间分段" }
    if (text.isBlank()) return base.copy(clearText = true)
    return base.copy(original = if (cuts.isNotEmpty() || text != source.text) marked(text,cuts) else "",
        clearText = false,parts = parts,readingSystem = system,cuts = cuts.toList())
}

fun applyText(line: Line, fields: Edit): Line {
    val source = line.editSource ?: line
    val manual = !fields.parts.isNullOrEmpty()
    // 整句旧稿使用 / 语法；逐词稿的 / 可以是正文，必须从 parts 和 cuts 独立投影。
    val plain = when {
        manual -> fields.parts.joinToString("") { it.text }
        fields.clearText -> ""
        fields.original.isNotEmpty() -> fields.original.replace("/","")
        else -> source.text
    }
    val breaks = if (manual) fields.cuts else buildList {
        var cursor = 0
        for (c in fields.original.glyphs()) if (c == "/") add(cursor) else cursor++
    }
    val retained = if (line.text == plain && !manual && line.segments.parts.isNullOrEmpty()) line else source
    val saved = if (manual || fields.clearText || fields.original.isNotEmpty())
        source.copy(editSource = null,segments = Edit(),breaks = emptyList()) else null
    val result = retained.copy(editSource = saved,breaks = breaks,segments = fields,
        translation = line.translation,machineTranslation = line.machineTranslation)
    if (result.text == plain) return result
    // 换字仍保留行起止；不能让原文的词时间、内嵌假名或歌曲读音附着到新文本。
    return result.copy(text = plain,words = emptyList(),timing = if (source.start == null) "none" else "line",
        language = if (kana.containsMatchIn(plain) && result.language == "zh") "ja" else result.language,
        tokens = emptyList(),cantoneseTokens = null,inlineReadings = emptyList(),pronunciation = "",
        readingReferences = emptyList(),readingSource = "")
}

private fun Annotator.newWord(text: String, yue: Boolean): Token {
    val tokens = if (yue) cantonese(text) else annotate(text)
    val token = tokens.singleOrNull()?.takeIf { it.text == text } ?: run {
        val language = when {
            han.containsMatchIn(text) || kana.containsMatchIn(text) -> if (yue) "zh" else "ja"
            Regex("[A-Za-z]").containsMatchIn(text) -> "en"
            else -> ""
        }
        val sound = if (language == "ja") tokens.joinToString("") { it.reading.ifEmpty { it.kanaPronunciation.ifEmpty { it.text } } }
            else tokens.map { it.reading }.filter { it.isNotEmpty() }.joinToString(" ")
        Token(text,sound,language,"按词组推测",text,"自定词组")
    }
    if (token.reading.isBlank() || token.readingCandidates.isNotEmpty()) return token
    return token.copy(readingCandidates = listOf(Candidate(token.reading,token.source)))
}

fun Annotator.edit(line: Line, input: Edit, scope: String = line.tokens.firstOrNull()?.scope.orEmpty()): Line {
    val fields = editFields(line,input)
    var next = applyText(line,fields)
    if (next.tokens.isEmpty()) next = enrich(listOf(next),scope).single()
    val parts = fields.parts ?: return next
    val yue = fields.readingSystem == "jyutping"
    fun Line.selected() = if (yue) cantoneseTokens.orEmpty() else tokens
    val source = next.editSource!!.selected()
    val automatic = next.selected().associateBy { it.tokenStart to it.text }
    var start = 0
    val key = next.lineKey
    val result = parts.map { p ->
        // 删除前文后，位置已变，先用 origin 找回原词的特殊唱法。
        val original = p.origin?.let { source.getOrNull(it) }?.takeIf { it.text == p.text }
        var t = original ?: automatic[start to p.text] ?: newWord(p.text,yue)
        t = t.copy(scope = scope,lineKey = key,tokenStart = start,
            readingSystem = if (t.language == "zh") "jyutping" else "default")
        start += p.text.sizeCp
        val before = t.beforeCorrection
        if (!p.reading.isNullOrEmpty()) t = t.copy(reading = p.reading,source = "本句用户校正",readingConflict = false)
        else if (p.reading != null && before != null) t = t.copy(reading = before.reading,source = before.source)
        if (!yue && han.containsMatchIn(p.text) && kana.containsMatchIn(p.reading.orEmpty()))
            t = t.copy(language = "ja",readingSystem = "default")
        if (t.language == "ja") t = t.copy(manualRomaji = p.roman.orEmpty(),
            rubyParts = if (!p.reading.isNullOrEmpty()) listOf(Ruby(p.text,t.reading)) else rubyParts(p.text,t.reading))
        t
    }
    return if (yue) next.copy(cantoneseTokens = result) else next.copy(tokens = applyRomaji(result),cantoneseTokens = null)
}
