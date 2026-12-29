package `fun`.asogi.utatomo.core.export

import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class Ink(val px: Int, val rgb: Int) {
    TITLE(40,0x282634), ARTIST(21,0x625c6d), LYRIC(30,0x282634), NOTE(21,0x605080), TRANSLATION(21,0x575360)
}
data class Run(val text: String, val ink: Ink, val top: Int)
interface PagePainter {
    fun width(text: String, ink: Ink): Float
    fun png(width: Int, height: Int, runs: List<Run>): ByteArray
}

private const val WIDTH = 960
private const val PAD = 54

// 先按绘制端的真实字体宽度折行；分页只发生在两行之间。每页独立编码，峰值只需一张位图。
internal fun renderImages(score: Score, rows: List<Row>, name: String, painter: PagePainter): Export {
    val runs = mutableListOf<Run>()
    var top = PAD
    fun append(text: String, ink: Ink, margin: Int = 0) {
        top += margin
        var start = 0
        while (start < text.length) {
            var end = start
            var space = -1
            while (end < text.length) {
                val next = text.offsetByCodePoints(end,1)
                if (end > start && painter.width(text.substring(start,next),ink) > WIDTH-PAD*2) break
                if (text[end].isWhitespace()) space = next
                end = next
            }
            if (end < text.length && space > start) end = space
            runs += Run(text.substring(start,end),ink,top)
            top += ink.px*3/2
            start = end
        }
    }
    append(score.title,Ink.TITLE)
    if (score.artist.isNotEmpty()) append(score.artist,Ink.ARTIST,9)
    top += 12
    for (row in rows) {
        append(row.text.ifEmpty { "· · ·" },Ink.LYRIC,16)
        row.sounds.forEach { append(it,Ink.NOTE) }
        append(row.translation,Ink.TRANSLATION)
        append(row.notes,Ink.TRANSLATION)
    }
    if (top+PAD <= 8192) return Export("png",name,painter.png(WIDTH,top+PAD,runs))
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        var index = 0
        var page = 0
        while (index < runs.size) {
            val shift = runs[index].top-PAD
            val lines = mutableListOf<Run>()
            while (index < runs.size) {
                val run = runs[index]
                if (run.top-shift+run.ink.px*3/2 > 2048-PAD) break
                lines += run.copy(top = run.top-shift)
                index++
            }
            zip.putNextEntry(ZipEntry(String.format(Locale.ROOT,"练唱谱-%04d.png",++page)))
            zip.write(painter.png(WIDTH,2048,lines))
            zip.closeEntry()
        }
    }
    return Export("zip",name,output.toByteArray())
}
