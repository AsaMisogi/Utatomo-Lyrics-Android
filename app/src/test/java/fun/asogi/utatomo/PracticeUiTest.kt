package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.ui.*
import `fun`.asogi.utatomo.ui.sources.songId
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.ui.library.append
import `fun`.asogi.utatomo.ui.score.*
import `fun`.asogi.utatomo.ui.settings.example
import `fun`.asogi.utatomo.ui.settings.previewMs
import `fun`.asogi.utatomo.media.coordinator.*
import org.junit.Assert.*
import org.junit.*
import org.junit.rules.TemporaryFolder

class PracticeUiTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun sixPalettesRemainReadable() {
        assertEquals(3,palettes.size)
        for(id in palettes.keys) for(mode in listOf("light","dark")) {
            val (paper,text,accent)=Theme(id,mode).colors()
            assertTrue(contrast(text,paper)>=4.5)
            assertTrue(contrast(accent,paper)>=4.5)
        }
        assertEquals(21.0,contrast("#ffffff","#000000"),1e-8)
        assertEquals(1.0,contrast("#292929","#292929"),1e-8)
    }
    @Test fun darkAndLightHaveDifferentCustomSlots() {
        val d=Theme().withColor(0,"#112233")
        val l=d.copy(mode="light").withColor(2,"#aabbcc")
        assertEquals("#112233",l.copy(mode="dark").colors()[0])
        assertEquals("#aabbcc",l.colors()[2])
        assertEquals(Palettes().light[0],l.colors()[0])
        assertEquals(l.colors(),l.copy(id="amber").colors("custom"))
        assertEquals(d.colors(),l.copy(id="tide",mode="dark").colors("custom"))
    }
    @Test fun amberPreviewStopsBeforeFollowingRubyAndRoman() {
        val ranges=sungRanges(example,previewMs,example.end!!)
        val kana=lyricCells(example).readings(example.breaks)
        val roman=lyricCells(example,true).readings(example.breaks)
        assertEquals(1f,ScoreSpan("を",3,4).fill(ranges))
        assertEquals(1f,kana.single { it.text=="ひかり" }.fill(ranges))
        assertEquals(0f,kana.single { it.text=="お" }.fill(ranges))
        assertEquals(0f,roman.single { it.text=="oikakete" }.fill(ranges))
    }
    @Test fun wordTimingClipsAllLayersByOriginalCodePoints() {
        val line=Line("光を",0,2200,words=listOf(Word(0,800,"光"),Word(1200,2200,"を")),timing="word",
            tokens=listOf(Token("光","ひかり","ja",romaji="hikari"),Token("を",language="ja",romaji="o")))
        val ranges=sungRanges(line,400,2200)
        for(roman in listOf(false,true)) {
            val marks=lyricCells(line,roman).readings(emptyList())
            assertEquals(.5f,marks.first().fill(ranges))
            if(roman)assertEquals(0f,marks.last().fill(ranges))
        }
        assertEquals(.5f,ScoreSpan("光",0,1).fill(ranges))
    }
    @Test fun cutsAndSupplementaryCharactersDoNotMoveTheNextReading() {
        val cells=Cells(listOf(Ruby("𠮷/野","よしの"),Ruby("/",""),Ruby("/",""),Ruby("道","みち")))
        assertEquals(listOf(ScoreSpan("よしの",0,2),ScoreSpan("みち",3,4)),cells.readings(listOf(1,2)))
    }
    @Test fun romanCentersAcrossTheWordWhileKanaBorrowsOnlyFreeSpace() {
        val line=Line("新しい",tokens=listOf(Token("新しい",language="ja",romaji="atarashii",
            rubyParts=listOf(Ruby("新","あたら"),Ruby("しい","")))))
        assertEquals(ScoreSpan("atarashii",0,3),lyricCells(line,true).readings(emptyList()).single())
        assertEquals(ScoreSpan("あたら",0,1),lyricCells(line).readings(emptyList()).single())
        val roman=fitReading(10f,40f,22f,10f,0f,0f)
        assertEquals(25f,roman.left+roman.width/2)
        val ruby=fitReading(10f,20f,13f,10f,4f,4f)
        assertTrue(ruby.left<10f && ruby.width>10f)
        assertEquals(15f,ruby.left+ruby.width/2)
        assertTrue(fitReading(10f,20f,13f,10f,4f,0f).width<=10f)
    }
    @Test fun libraryTailKeepsEarlierEntriesAndTheirRelocationActions() {
        LibraryRepository(temp.newFile(),Jdbc,{false},{it.lowercase()}).use { r ->
            r.add((1..52).map { track("歌 $it",uri="content://test/$it") },"")
            val first=r.query("library")
            val both=first.append(r.query("library",page=1))
            assertEquals(50,first.tracks.size)
            assertEquals(first.tracks,both.tracks.take(50))
            assertEquals(52,both.tracks.size)
            assertEquals(both.tracks.map { it.key }.toSet(),both.unavailable)
        }
    }
    @Test fun skipInterludeAndStayInBounds() {
        val lines=listOf(Line("A"),Line(""),Line(" "),Line("B"))
        assertEquals(3,nextLine(lines,0,1))
        assertEquals(0,nextLine(lines,3,-1))
        assertNull(nextLine(lines,3,1))
        assertNull(nextLine(emptyList(),0,-1))
    }
    @Test fun shortcutStepRoundsAsDesktopDoes() {
        assertEquals(1,step(10,true))
        assertEquals(16,step(155,true))
        assertEquals(155,step(155,false))
    }
    @Test fun songLinkOnlySelectsNeteaseSong() {
        assertEquals("123",songId(" 123 "))
        assertEquals("874",songId("网易云音乐 https://music.163.com/#/song?id=874&userid=111"))
        assertEquals("927",songId("https://y.music.163.com/m/song?id=927"))
        assertEquals("",songId("https://fake.music.163.com/song?id=123"))
        assertEquals("",songId("https://music.163.com/playlist?id=555"))
        assertEquals("",songId("0"))
    }
    @Test fun startupIsNotASampleUntilLoaded() {
        assertEquals("未连接",Playback().label())
        assertEquals("体验示例",Playback(track=track("示例")).label())
    }
    @Test fun sourceFilterAndClearOnlyTargetTheirOwnRows() {
        LibraryRepository(temp.newFile(),Jdbc,{true},{it.lowercase()}).use { r ->
            val cloud=track("Song",id="777")
            val other=track("Song",externalPackage="player")
            val local=track("Song",uri="content://song")
            listOf(cloud,other,local).forEach { r.played(it) }
            assertEquals(2,r.query(source="cloud").total)
            assertEquals(cloud.key,r.query(source="netease").tracks.single().key)
            r.clearHistory("other")
            assertEquals(0,r.query(source="other").total)
            assertEquals(2,r.query().total)
        }
    }
    @Test fun membershipSurvivesHeartToggleAndReopen() {
        LibraryRepository(temp.newFile(),Jdbc,{true},{it.lowercase()}).use { r ->
            val id=r.createPlaylist("练唱")
            val t=track("demo",uri="content://test")
            r.add(listOf(t),id)
            r.favorite(t.key,true)
            r.favorite(t.key,false)
            assertTrue(r.listsFor(t.key).values.single())
            r.membership(id,t.key,false)
            assertFalse(r.listsFor(t.key).values.single())
            assertTrue(r.get(t.key).inLibrary)
        }
    }
}
