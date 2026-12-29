package `fun`.asogi.utatomo.ui.score

import `fun`.asogi.utatomo.core.lyrics.Cells
import `fun`.asogi.utatomo.core.lyrics.SungRange
import `fun`.asogi.utatomo.core.lyrics.fillPercent
import `fun`.asogi.utatomo.core.model.sizeCp
import `fun`.asogi.utatomo.core.model.sliceCp

/** 两个读音层都用原文的码点区间，而不是读音长度或 UTF-16 下标。 */
internal data class ScoreSpan(val text: String, val start: Int, val end: Int) {
    fun fill(ranges: List<SungRange>) = fillPercent(ranges,start,end).toFloat()/100f

    fun intersect(from: Int, until: Int): ScoreSpan {
        val a=maxOf(start,from)
        val b=minOf(end,until)
        if(a==start && b==end) return this
        fun index(at: Int)=(at-start)*text.sizeCp/(end-start)
        return ScoreSpan(text.sliceCp(index(a),index(b)),a,b)
    }
}

internal fun Cells.readings(cuts: List<Int>): List<ScoreSpan> {
    var at=0
    var cut=0
    return buildList {
        for(cell in cells) {
            val begin=at
            // 仅跳过排版加入的换气符，逐词稿中的字面斜线仍占一个字。
            for(c in cell.text.codePoints().toArray()) {
                if(c=='/'.code && cuts.getOrNull(cut)==at) cut++ else at++
            }
            if(at>begin && cell.reading.isNotBlank()) add(ScoreSpan(cell.reading,begin,at))
        }
    }
}

internal data class ReadingFit(val left: Float,val width: Float)

// 悬挑的上限由同层相邻标记决定；两侧对称借位，保证中心仍在原词上。
internal fun fitReading(left: Float,right: Float,natural: Float,em: Float,
                        freeBefore: Float,freeAfter: Float): ReadingFit {
    val borrow=minOf(.18f*em,freeBefore,freeAfter).coerceAtLeast(0f)
    val width=minOf(natural,(right-left+2*borrow-.06f*em).coerceAtLeast(1f))
    return ReadingFit((left+right-width)/2,width)
}
