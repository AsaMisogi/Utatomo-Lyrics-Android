package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.lyrics.*
import org.junit.Assert.*
import org.junit.Test

class LyricsTest {
    @Test fun fractionsOffsetsAndMultipleTags() {
        val lines = parseLyrics("[offset:-50]\n[00:01.2][01:02.034]歌\n[01:03.56]次")
        assertEquals(listOf(1150L,61984L,63510L),lines.map { it.start })
        assertEquals(61984L,lines.first().end)
    }
    @Test fun bilingualDuplicates() {
        val lines = parseLyrics("[00:01]君と\n[00:01]与你\n[00:01]君と\n[00:01]with you\n[00:04]歌う")
        assertEquals(2,lines.size)
        assertEquals("与你 / with you",lines.first().translation)
    }
    @Test fun yrcAndEnhanced() {
        val y = parseLyrics("[1000,900](1000,300,0)君(1300,600,0)と").single()
        assertEquals(1900L,y.words.last().end)
        assertEquals("君と",y.text)
        val e = parseLyrics("[00:01]<00:01.000>Hello <00:01.500>world<00:02.000>\n[00:03]Next")
        assertEquals("Hello world",e.first().text)
        assertEquals(2000L,e.first().words.last().end)
        assertEquals(3000L,parseLyrics("[00:01]<00:01>君\n[00:03]次")[0].words.single().end)
    }
    @Test fun alignNearestAndSkipMissing() {
        val lines = parseLyrics("[00:01]a\n[00:03]b\n[00:05]c")
        val out = alignTranslation(lines,"[00:01.700]甲\n[00:03.701]乙\n[00:05.2]丙\n[00:50]无")
        assertEquals(listOf("甲","","丙"),out.map { it.translation })
        assertEquals("译",alignTranslation(parseLyrics("原"),"译").single().translation)
    }
    @Test fun strictPronunciationBoundaries() {
        val lines = parseLyrics("[00:01]明日\n[00:01.1]世界\n[00:02]光")
        assertEquals(listOf("a su","","hi"),alignPronunciation(lines,"[00:01]a su\n[00:02.350]hi").map { it.pronunciation })
        assertEquals("",alignPronunciation(lines,"[00:00.9]a\n[00:01.1]b").first().pronunciation)
        assertEquals("",alignPronunciation(lines,"[00:02.351]hi").last().pronunciation)
    }
    @Test fun alignedAndUnalignedManualRuby() {
        val source = Line("青空",tokens=listOf(Token("青空","そら","ja",romaji="sora")))
        assertEquals(listOf(Ruby("青空","sora")),lyricCells(source,true).cells)
        val manual = source.copy(segments=Edit(original="青/空",kana="そ/ら"))
        assertEquals(listOf(Ruby("青","そ"),Ruby("/",""),Ruby("空","ら")),lyricCells(manual).cells)
        val other = manual.copy(segments=manual.segments.copy(kana="そら"),breaks=listOf(1))
        assertEquals("そら",lyricCells(other).unaligned)
        assertEquals(listOf(Ruby("青/空","")),lyricCells(other).cells)
    }
    @Test fun gapAndUntimed() {
        val lines = parseLyrics("[00:01]歌\n[00:03]\n[00:05]次")
        assertEquals(listOf(-1,0,1),listOf(999L,1000L,3000L).map { activeLine(lines,it) })
        assertEquals("",lines[1].text)
        assertEquals(-1,activeLine(parseLyrics("自由阅读"),4000))
        assertTrue(sungRanges(Line("无"),1000,4000).isEmpty())
    }
    @Test fun strictEncodingAndSizeLimit() {
        val s = "[00:01]歌词"
        for (cs in listOf("UTF-8","UTF-16","GB18030")) assertEquals(s,readText(s.toByteArray(charset(cs))))
        assertEquals(s,readText(("\uFEFF"+s).toByteArray()))
        assertThrows(IllegalArgumentException::class.java) { readText(ByteArray(4194305)) }
        assertThrows(IllegalArgumentException::class.java) { readText(byteArrayOf(-1)) }
    }
    @Test fun inlineOnlyWithoutWordTimes() {
        val a = parseLyrics("𠮷逃(に)げ出（だ）したい").single()
        assertEquals(listOf(1,3),a.inlineReadings.map { it.start })
        assertEquals("君と（ずっと）歌う",parseLyrics("君と（ずっと）歌う").single().text)
        assertTrue(parseLyrics("[00:01]<00:01>君(きみ)").single().inlineReadings.isEmpty())
    }
    @Test fun independentPausesOverlapsAndWebQuantization() {
        val line = parseLyrics("[0,3000](200,600,0)青(2000,800,0)空").single()
        assertEquals(listOf(SungRange(0,1.0),SungRange(1,1.0)),sungRanges(line,1500,3000))
        assertEquals(1.5,sungRanges(line,2400,3000)[1].end,0.0)
        val overlap = parseLyrics("[0,2000](0,1000,0)天(500,1000,0)地").single()
        assertEquals(50.0,fillPercent(sungRanges(overlap,750,2000,true),0,2),0.0)
        val glyph = Line("𠮷",0)
        assertEquals(.5,sungRanges(glyph,500,1000).single().end,0.0)
        assertEquals(33.5,fillPercent(sungRanges(glyph,333,1000,true),0,2),0.0)
    }
}

class MatchingTest {
    private val selected = Song("1","Song","Singer","Studio",180000)
    @Test fun durationAlbumAndQueue() {
        val other = selected.copy(id="2",album="Live",duration=240000)
        val live = selected.copy(id="3",title="Song (Live)")
        assertEquals(selected,rankSongs(listOf(other,selected,live),"Song","Singer","Studio",180000).first())
        val ranked = rankSongs(listOf(selected.copy(fromQueue=true),selected,other),"Song","Singer")
        assertEquals(2,ranked.size)
        assertTrue(ranked.first().fromQueue)
        assertTrue(sameRecording(selected,selected.copy(duration=182500)))
        assertFalse(sameRecording(selected,live))
        assertFalse(sameRecording(selected,other))
        assertEquals(.25,similarity("tide","diet"),0.0)
    }
    @Test fun pairedVersionsAndCoverage() {
        val payload = mapOf("yrc" to "[1000,2000](1000,2000,0)Hello world","lrc" to "[00:01]Hello world",
            "ytlrc" to "你好","tlyric" to "世界","romalrc" to "so ra","yromalrc" to "u chu u")
        val v = lyricVersions(payload)
        assertEquals(listOf("yrc","lrc"),v.map { it.id })
        assertEquals(listOf("你好","世界"),v.map { it.translation })
        assertEquals(listOf("u chu u","so ra"),v.map { it.pronunciation })
        for (y in listOf("[1000,100](1000,100,0)H","Hello world"))
            assertEquals("lrc",lyricVersions(payload+("yrc" to y)).first().id)
        assertTrue(lyricVersions(mapOf("yrc" to null,"lrc" to "[00:00]")).isEmpty())
    }
    private val broken = "[00:50.121]Bright morning\n[00:50.172]君の光\n[00:58.126]Next"
    @Test fun shortIntervalsAndExclusions() {
        assertEquals(51L,timingIssues(parseLyrics(broken)).single().interval)
        for (s in listOf("[00:00]作曲 : Artist\n[00:00.020]作词 : Artist",
            "[1000,100](1000,100,0)hello\n[1100,1000](1100,1000,0)world","[00:00]ABCD\n[00:00.800]"))
            assertTrue(timingIssues(parseLyrics(s)).isEmpty())
        assertEquals(1,timingIssues(parseLyrics("[00:00]ABCD\n[00:00.799]")).size)
    }
    @Test fun verifiedAlternativeRetainsSource() {
        val better = "[00:49.1]Bright morning\n[00:52.2]君(きみ)の光\n[00:57.46]Next"
        fun options(second: String?) = lyricOptions(selected,listOf(selected.copy(id="2"))) {
            mapOf("lrc" to if (it == "1") broken else second ?: throw java.io.IOException())
        }
        assertEquals(listOf("2:lrc","lrc"),options(better).map { it.id })
        assertEquals(1,options(null).size)
        assertEquals(1,options("[00:01]Different").size)
    }
}
