package `fun`.asogi.utatomo.core.editing

import `fun`.asogi.utatomo.core.language.han
import `fun`.asogi.utatomo.core.model.*

/** 只存可写的差异，结构操作共享不可变的旧词；改读音本身不消耗结构撤销步数。 */
class WordEditor(private val line: Line) {
    private data class Draft(val part: Part, val cuts: List<Int> = emptyList())
    private data class Snapshot(val words: List<Draft>, val selected: Int, val system: String)
    private val history = ArrayDeque<Snapshot>()
    private val initialSystem = if (line.cantoneseTokens == null) "default" else "jyutping"
    var system = initialSystem
        private set
    private var words: List<Draft> = run {
        var cursor = 0
        line.displayTokens.mapIndexed { i,t ->
            val start = cursor
            cursor += t.text.sizeCp
            val saved = line.segments.parts?.getOrNull(i)
            val part = saved ?: Part(t.text,i.takeIf { (line.editSource ?: line).text == line.text })
            Draft(part,line.breaks.filter { it in start until cursor }.map { it-start })
        }.ifEmpty { listOf(Draft(Part(line.text))) }
    }
    private val initial = words.map { it.part }.filter { it.text.isNotEmpty() }
    var selected = 0
        private set
    val canUndo get() = history.isNotEmpty()
    val parts get() = words.map { it.part }
    private val word get() = words[selected]

    fun select(index: Int) { require(index in words.indices); selected = index }
    private fun remember() {
        if (history.size == 32) history.removeFirst()
        history.addLast(Snapshot(words,selected,system))
    }
    fun undo() {
        val state = history.removeLastOrNull() ?: return
        words = state.words; selected = state.selected; system = state.system
    }
    private fun replace(n: Int, vararg new: Draft) {
        words = words.take(selected)+new+words.drop(selected+n)
    }
    fun setText(text: String) {
        if (text != word.part.text) replace(1,Draft(Part(text),word.cuts.filter { it == 0 }))
    }
    fun setReading(reading: String?, roman: String? = null) {
        replace(1,word.copy(part = word.part.copy(reading = reading,roman = roman)))
    }
    fun switchSystem() {
        remember()
        system = if (system == "default") "jyutping" else "default"
        words = words.map { if (han.containsMatchIn(it.part.text)) Draft(Part(it.part.text),it.cuts) else it }
    }
    fun split(at: Int) {
        val text = word.part.text
        require(at in 1 until text.sizeCp)
        remember()
        replace(1,Draft(Part(text.sliceCp(0,at)),word.cuts.filter { it < at }),
            Draft(Part(text.sliceCp(at)),word.cuts.filter { it >= at }.map { it-at }))
    }
    fun merge() {
        require(selected < words.lastIndex)
        remember()
        val b = words[selected+1]
        replace(2,Draft(Part(word.part.text+b.part.text),word.cuts+b.cuts.map { it+word.part.text.sizeCp }))
    }
    fun toggleCut(position: Int = 0) {
        val n = word.part.text.sizeCp
        require(position in 0..n)
        val i = if (position == n) selected+1 else selected
        val at = if (position == n) 0 else position
        require((i > 0 || at > 0) && i in words.indices && words[i].part.text.isNotEmpty())
        remember()
        val cuts = words[i].cuts
        words = words.toMutableList().apply {
            this[i] = this[i].copy(cuts = if (at in cuts) cuts-at else (cuts+at).sorted())
        }
    }
    fun add(text: String = "") {
        remember()
        selected++
        replace(0,Draft(Part(text)))
    }
    fun remove() {
        remember()
        replace(1)
        if (words.isEmpty()) words = listOf(Draft(Part("")))
        if (selected == 0) replace(1,word.copy(cuts = word.cuts.filter { it > 0 }))
        selected = minOf(selected,words.lastIndex)
    }
    fun fields(): Edit {
        val valid = words.filter { it.part.text.isNotEmpty() }
        val parts = valid.map { it.part }
        var cursor = 0
        val cuts = valid.flatMap { w ->
            val local = w.cuts.map { cursor+it }.filter { it > 0 }
            cursor += w.part.text.sizeCp
            local
        }
        // 只改换气点时，整句手写注音仍有效。
        val old = if (parts == initial && initialSystem == system) line.segments else Edit()
        return Edit(kana = old.kana,roman = old.roman,parts = parts,cuts = cuts,readingSystem = system)
    }
}
