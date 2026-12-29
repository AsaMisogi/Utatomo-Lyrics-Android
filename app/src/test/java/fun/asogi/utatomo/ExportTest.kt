package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.export.*
import `fun`.asogi.utatomo.core.editing.*
import `fun`.asogi.utatomo.core.language.*
import `fun`.asogi.utatomo.core.lyrics.*
import com.google.gson.JsonParser
import org.junit.Test
import org.junit.Assert.*
import java.io.*
import java.util.zip.ZipInputStream
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.font.FontRenderContext
import javax.imageio.ImageIO

// 桌面 JVM 没有 android.graphics。复用生产分页与层次算法，用 JDK 字体实际绘图、编码并解码每页。
private class JvmPainter : PagePainter {
    private val fonts = Ink.entries.associateWith { Font("Dialog",if (it == Ink.TITLE) Font.BOLD else Font.PLAIN,it.px) }
    private val context = FontRenderContext(null,true,true)
    override fun width(text: String, ink: Ink) = fonts.getValue(ink).getStringBounds(text,context).width.toFloat()
    override fun png(width: Int, height: Int, runs: List<Run>): ByteArray {
        val page = BufferedImage(width,height,BufferedImage.TYPE_INT_RGB)
        val g = page.createGraphics()
        g.color = Color(0xfaf8f4)
        g.fillRect(0,0,width,height)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        runs.forEach { r ->
            g.color = Color(r.ink.rgb)
            g.font = fonts.getValue(r.ink)
            g.drawString(r.text,54,r.top+g.fontMetrics.ascent)
        }
        g.dispose()
        return ByteArrayOutputStream().use { check(ImageIO.write(page,"png",it)); it.toByteArray() }
    }
}

class ExportTest {
    private val lines = parseLyrics("[0,2000](0,500,0)青(1000,1000,0)空\n[00:02.125]風\n[00:05.500]\n[01:02:03]光").toMutableList()
    init {
        lines[0] = applyText(lines[0].copy(tokens=listOf(Token("青空","そら","ja",romaji="sora"))),
            Edit("青/空","そ/ら","so/ra",notes=listOf("换气","尾音")))
        lines[1] = applyText(lines[1],Edit("風/よ")).copy(tokens=listOf(Token("風","かぜ","ja",romaji="kaze"),
            Token("よ",language="ja",romaji="yo")),translation="风啊 <&>")
    }
    private val score = captureScore(lines,"歌/<*星*>","演唱者",65000)
    private fun text(o: Options, s: Score = score) = buildExport(s,o).bytes.decodeToString()

    @Test fun structureAndPrivacy() {
        lines[0] = Line("旧")
        val doc = JsonParser.parseString(text(Options("json"))).asJsonObject
        assertEquals("utatomo.score/1",doc["schema"].asString)
        val rows = doc["lines"].asJsonArray
        val a = rows[0].asJsonObject
        val b = rows[1].asJsonObject
        assertEquals("青/空",a["segmentedText"].asString)
        assertEquals("そ/ら",a["readings"].asJsonObject["kana"].asString)
        assertFalse(a.has("tokens"))
        assertEquals(1000,a["words"].asJsonArray[1].asJsonObject["start"].asInt)
        assertEquals("風よ",b["text"].asString)
        assertTrue(b["words"].asJsonArray.isEmpty)
        assertFalse(b.has("editSource"))
        assertFalse(b["tokens"].asJsonArray[0].asJsonObject.has("scope"))
        val plain = text(Options("json",2,2,"none",false,false))
        for (k in listOf("readings","segmentedText","tokens","translation")) assertFalse(plain.contains(k))
    }

    @Test fun notesOptInAcrossFormats() {
        for (fmt in listOf("lrc","vtt","srt","md","txt","json")) {
            assertFalse(text(Options(fmt)).contains("换气"))
            assertTrue(text(Options(fmt,last=1,reading="none",segments=false,notes=true)).contains("尾音"))
        }
        assertEquals("青空\nsora\n",text(Options("txt",last=1,reading="roman",segments=false)))
        assertEquals("風/よ\n",text(Options("txt",2,2,"none",translation=false)))
    }

    @Test fun subtitlesAndEscaping() {
        val srt = text(Options("srt",2,2))
        assertTrue(srt.startsWith("1\n00:00:02,125 --> 00:00:05,500\n風/よ"))
        assertTrue(srt.contains("风啊 &lt;&amp;&gt;"))
        val vtt = text(Options("vtt"))
        assertTrue(vtt.startsWith("WEBVTT\n\n1\n"))
        assertTrue(vtt.contains("3\n00:01:02.030 --> 00:01:05.000"))
        assertFalse(vtt.contains("00:00:05.500 -->"))
        assertTrue(text(Options("srt",4),score.copy(duration=0)).contains("00:01:05,030"))
        assertEquals("[00:05.500]\n",text(Options("lrc",3,3)))
        assertTrue(text(Options("md")).contains("&lt;\\*星\\*&gt;"))
        assertThrows(IllegalArgumentException::class.java) { text(Options("srt",3,3)) }
    }

    @Test fun noInventedTimesOrInvalidExcerpt() {
        val plain = captureScore(parseLyrics("A/B"),"con")
        assertEquals("A/B\n",text(Options("txt",segments=false),plain))
        assertTrue(buildExport(plain,Options("txt")).stem.startsWith("_con"))
        for (fmt in listOf("lrc","srt","vtt"))
            assertThrows(IllegalArgumentException::class.java) { text(Options(fmt),plain) }
        for ((i,j) in listOf(0 to 1,2 to 1,1 to 2))
            assertThrows(IllegalArgumentException::class.java) { text(Options("txt",i,j),plain) }
    }

    @Test fun chineseAndStandaloneSokuon() {
        val zh = captureScore(listOf(engine().line("青空")),"")
        assertEquals("青空\ncing1 hung1\n",text(Options("txt"),zh))
        val tokens = applyRomaji(listOf(Token("知","し","ja"),Token("っ","っ","ja"),Token("て",language="ja")))
        val ja = captureScore(listOf(Line("知って",tokens=tokens)),"")
        assertEquals("知って\nしって\nshi tte\n",text(Options("txt"),ja))
        val middle = JsonParser.parseString(text(Options("json"),ja)).asJsonObject["lines"].asJsonArray[0]
            .asJsonObject["tokens"].asJsonArray[1].asJsonObject
        assertEquals("",middle["roman"].asString)
        assertEquals("っ",middle["reading"].asString)
    }

    @Test fun decodablePngAndLongScoreZip() {
        val painter = JvmPainter()
        val single = buildExport(score,Options("png",notes=true),painter)
        assertEquals("png",single.extension)
        assertEquals(960,ImageIO.read(single.bytes.inputStream()).width)
        File("build/score.png").writeBytes(single.bytes)
        val long = buildExport(score.copy(lines=List(80) { score.lines }.flatten()),Options("png"),painter)
        assertEquals("zip",long.extension)
        ZipInputStream(long.bytes.inputStream()).use { z ->
            var count = 0
            while (true) {
                val entry = z.nextEntry ?: break
                assertEquals("练唱谱-"+(++count).toString().padStart(4,'0')+".png",entry.name)
                val page = ImageIO.read(z.readBytes().inputStream())
                assertEquals(960,page.width)
                assertEquals(2048,page.height)
            }
            assertTrue(count > 1)
        }
    }
}
