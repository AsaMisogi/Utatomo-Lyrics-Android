package `fun`.asogi.utatomo.core.lyrics

import `fun`.asogi.utatomo.core.model.*

// 隐藏粤拼不能回退到日语分词（纯中文会被误标假名），也不改变查词和编辑的词序。
fun Line.withCantonese(enabled: Boolean): Line {
    if(enabled || segments.readingSystem=="jyutping" || cantoneseTokens==null) return this
    return copy(cantoneseTokens=cantoneseTokens.map {
        if(it.language=="zh") it.copy(reading="",rubyParts=emptyList()) else it
    })
}

data class Cells(val cells: List<Ruby>, val unaligned: String = "")

// 断点只改变视觉排版，不计入音轨长度。不能唯一对齐的手写唱法单独成行。
fun lyricCells(line: Line, roman: Boolean = false): Cells {
    val tokens = line.displayTokens
    val e = line.segments
    val manual = if (roman) e.roman else e.kana
    val out = mutableListOf<Ruby>()
    if (manual.isNotEmpty()) {
        val bases = e.original.ifEmpty { line.text }.split('/')
        val notes = manual.split('/')
        if (bases.size == notes.size && (bases.size > 1 || tokens.size == 1)) {
            for ((i,base) in bases.withIndex()) {
                if (i > 0) out += Ruby("/","")
                out += Ruby(base,notes[i])
            }
            return Cells(out)
        }
    }
    var cursor = 0
    for (token in tokens.ifEmpty { listOf(Token(line.text)) }) {
        val parts = if (roman && token.language == "ja") listOf(Ruby(token.text,token.romaji))
            else token.rubyParts.ifEmpty { listOf(Ruby(token.text,token.reading)) }
        for (part in parts) {
            var text = part.text
            val stop = cursor + text.sizeCp
            for (cut in line.breaks.asReversed()) if (cut in cursor until stop) {
                val at = cut-cursor
                if (at == 0) out += Ruby("/","") else text = text.sliceCp(0,at)+"/"+text.sliceCp(at)
            }
            if (text.isNotEmpty()) out += Ruby(text,if (manual.isEmpty()) part.reading else "")
            cursor = stop
        }
    }
    return Cells(out,manual)
}
