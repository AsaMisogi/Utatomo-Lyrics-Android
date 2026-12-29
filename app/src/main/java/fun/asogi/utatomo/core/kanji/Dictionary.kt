package `fun`.asogi.utatomo.core.kanji

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.language.*
import com.google.gson.JsonParser
import java.io.Closeable

// 顺序是字典格式的一部分（scripts/sync_desktop_assets.py 中的 kinds 位图）。
enum class Kind { KUN, ON, WORD, NAME }
data class Entry(
    val text: String, val kind: Kind?, val on: List<String> = emptyList(),
    val kun: List<String> = emptyList(), val name: List<String> = emptyList(),
    val strokes: Int = 0, val gloss: String = "", val readings: List<Pair<String,String>> = emptyList(),
)
data class Page(val entries: List<Entry>, val total: Int, val offset: Int) {
    val hasMore get() = offset+entries.size < total
}

private fun clean(value: String) = hira(value).replace(Regex("""[-.・\s]"""), "")
fun pickReading(glyph: String, value: String, target: String? = null): String {
    val parts = value.split('.', '・', limit = 2)
    if (parts.size == 2 && target != null && target.startsWith(glyph)) {
        val tail = hira(target.removePrefix(glyph))
        if (hira(parts[1]).startsWith(tail)) return clean(parts[0])+tail
    }
    return clean(value)
}

class Dictionary(private val db: Sql) : Closeable {
    override fun close() = db.close()

    private fun entry(row: List<String?>): Entry {
        val text = row[0]!!
        val kind = row[1]?.toInt()?.let { Kind.entries[it] }
        val detail = JsonParser.parseString(row[2]).asJsonArray
        fun strings(i: Int) = detail[i].asJsonArray.map { it.asString }
        return if (kind == Kind.WORD) Entry(text,kind, readings = detail[0].asJsonArray.map {
            it.asJsonArray.run { get(0).asString to get(1).asString }
        }) else Entry(text,kind,strings(0),strings(1),strings(2),detail[3].asInt,detail[4].asString)
    }

    fun search(input: String, kind: Kind? = null, offset: Int = 0): Page {
        require(offset >= 0)
        val q = input.trim()
        if (q.isEmpty()) return Page(emptyList(),0,offset)
        val key = clean(q).lowercase()
        val sound = if (key.matches(Regex("[ぁ-ゖー]+|[a-z'’āīūēō]+"))) readingKana(key) else ""
        val args = mutableListOf<String>()
        val hits = if (sound.isNotEmpty()) {
            args += sound
            val filter = if (kind == null) "" else " AND kind="+kind.ordinal
            // 同音字先于词，纯名乘命中放到最后。一个字同时命中多组只取最小 kind。
            "SELECT id,min(kind) k,CASE WHEN min(kind)=3 THEN 1 ELSE 0 END priority,0 seq " +
                "FROM sound WHERE kana=?${filter} GROUP BY id"
        } else {
            val queries = mutableListOf<String>()
            if (kind != Kind.WORD) {
                val glyphs = q.glyphs().distinct()
                val places = glyphs.joinToString(",") { "?" }
                args += q
                args += glyphs
                val filter = if (kind == null) "" else " AND (kinds & "+(1 shl kind.ordinal)+")<>0"
                queries += "SELECT id,"+(kind?.ordinal ?: "NULL")+" k,1 priority,instr(?,text) seq " +
                    "FROM entry e WHERE word=0 AND text IN (${places})${filter}"
            }
            if (kind == null || kind == Kind.WORD) {
                args += listOf(q,q)
                queries += "SELECT e.id,2 k,CASE WHEN e.text=? AND length(e.text)>1 THEN 0 " +
                    "WHEN e.text=p.fragment THEN 2 ELSE 3 END priority,0 seq FROM part p " +
                    "JOIN entry e ON e.id=p.id WHERE p.fragment=?"
            }
            queries.joinToString(" UNION ALL ")
        }
        val total = db.query("SELECT count(*) FROM (${hits})", args).single().first()!!.toInt()
        val page = db.query("SELECT e.text,h.k,e.details FROM (${hits}) h JOIN entry e ON e.id=h.id " +
            "ORDER BY h.priority,h.seq,h.id LIMIT 40 OFFSET ?",args+offset.toString())
        return Page(page.map(::entry), total, offset)
    }

    // 未登录词先查整词，不按搜索页顺序拿包含它的别的词。其次才按单字补读。
    fun fallback(text: String): String {
        fun exact(s: String): String? {
            val entries = db.query("SELECT text,CASE WHEN word=1 THEN 2 END,details FROM entry " +
                "WHERE text=? ORDER BY word DESC", listOf(s)).map(::entry)
            return entries.firstNotNullOfOrNull { e -> e.readings.firstOrNull()?.first ?:
                (e.kun.firstOrNull() ?: e.on.firstOrNull() ?: e.name.firstOrNull())?.let { pickReading(s,it,s) } }
        }
        return exact(text) ?: text.glyphs().joinToString("") { if (han.containsMatchIn(it)) exact(it).orEmpty() else hira(it) }
    }
}
