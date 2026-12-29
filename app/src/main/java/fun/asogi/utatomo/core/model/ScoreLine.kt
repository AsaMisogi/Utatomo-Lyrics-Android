package `fun`.asogi.utatomo.core.model

import com.google.gson.GsonBuilder

// 持久化偏移量和逐字时间均按 Unicode 码点。Android Canvas 的 UTF-16 游标只在绘制时换算。
val String.sizeCp: Int get() = codePointCount(0, length)
fun String.sliceCp(start: Int, end: Int = sizeCp): String =
    substring(offsetByCodePoints(0, start), offsetByCodePoints(0, end))
fun String.glyphs() = codePoints().toArray().map { String(Character.toChars(it)) }

private val json = GsonBuilder().disableHtmlEscaping().create()
// Python json.dumps(..., ensure_ascii=False) 在元素之间有空格，嵌套键也必须逐字相等。
fun desktopKey(vararg fields: Any?): String = fields.joinToString(", ", "[", "]") {
    json.toJson(it).replace("\\u2028", "\u2028").replace("\\u2029", "\u2029")
}

data class Word(val start: Long, val end: Long?, val text: String)
data class Hint(val start: Int, val text: String, val reading: String)
data class Reference(val pronunciation: String, val source: String)
data class Ruby(val text: String, val reading: String)
data class Candidate(val reading: String, val source: String, val romaji: String = "")
data class Token(
    val text: String, val reading: String = "", val language: String = "",
    val source: String = "", val lemma: String = "", val pos: String = "",
    val kanaPronunciation: String = "", val romaji: String = "", val manualRomaji: String = "",
    val readingCandidates: List<Candidate> = emptyList(), val readingConflict: Boolean = false,
    val rubyParts: List<Ruby> = emptyList(), val readingReference: String = "",
    val beforeCorrection: Candidate? = null, val readingSystem: String = "default",
    val lineKey: String = "", val tokenStart: Int = 0, val scope: String = "",
)

// null 表示继承；空串是用户主动撤销某个位置的修正。
data class Part(val text: String, val origin: Int? = null, val reading: String? = null, val roman: String? = null)
data class Edit(
    val original: String = "", val kana: String = "", val roman: String = "",
    val clearText: Boolean = false, val parts: List<Part>? = null,
    val readingSystem: String = "default", val cuts: List<Int> = emptyList(),
    val notes: List<String>? = null,
)
data class Line(
    val text: String, val start: Long? = null, val end: Long? = null,
    val words: List<Word> = emptyList(),
    val timing: String = if (words.isNotEmpty()) "word" else if (start == null) "none" else "line",
    val translation: String = "", val machineTranslation: Boolean = false,
    val inlineReadings: List<Hint> = emptyList(), val pronunciation: String = "",
    val readingReferences: List<Reference> = emptyList(), val language: String = "",
    val tokens: List<Token> = emptyList(), val cantoneseTokens: List<Token>? = null,
    val readingSource: String = "", val breaks: List<Int> = emptyList(),
    val segments: Edit = Edit(), val editSource: Line? = null,
) {
    val lineKey get() = desktopKey(start, text)
    val displayTokens get() = cantoneseTokens ?: tokens
}
