package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.media.external.*
import `fun`.asogi.utatomo.media.local.SAMPLE
import `fun`.asogi.utatomo.ui.*
import `fun`.asogi.utatomo.ui.library.libraryTitle
import `fun`.asogi.utatomo.ui.player.offsetLabel
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class RefinementTest {
    private var now=10_000L
    private val clock=PlaybackClock { now }

    @Test fun excludesBothInstalledVariantsButNotIndependentTestSessions() {
        val release="fun.asogi.utatomo"
        val debug="$release.debug"
        val testPlayer="$debug.test"
        for(own in listOf(release,debug,"another.variant")) {
            assertFalse(isExternalPlayer(own,own))
            assertFalse(isExternalPlayer(release,own))
            assertFalse(isExternalPlayer(debug,own))
            assertTrue(isExternalPlayer(testPlayer,own))
            assertTrue(isExternalPlayer(NETEASE,own))
        }
    }

    @Test fun sourceNamesPreferKnownPlayersAndReadableSystemLabels() {
        assertEquals("网易云音乐",playerName(NETEASE) { null })
        assertEquals("QQ音乐",playerName("com.tencent.qqmusic") { "QQ Music" })
        assertEquals("晨光播放器",playerName("dev.example.audio") { " 晨光播放器 " })
    }

    @Test fun inaccessibleOrMissingLabelsNeverExposeAPackageName() {
        val pkg="dev.example.audio"
        for(label in listOf(null,"  ",pkg," fun.asogi.utatomo.debug "))
            assertEquals("手机音乐",playerName(pkg) { label })
        assertEquals("手机音乐",playerName(pkg) { throw SecurityException() })
    }

    @Test fun mediumDriftSettlesIn420MsBothWays() {
        for (drift in listOf(-350L,350L)) {
            val key=drift.toString()
            clock.update(key,Anchor(2000,now,true))
            now+=1000
            clock.update(key,Anchor(3000+drift,now,true))
            assertEquals(3000L,clock.read())
            repeat(42) {
                val last=clock.read()
                now+=10
                assertTrue(clock.read()>=last)
            }
            assertEquals(3420+drift,clock.read())
        }
    }
    @Test fun halfSpeedNeverRunsBackwardsAtBoundary() {
        clock.update("a",Anchor(5000,now,true,.5f))
        now+=2000
        clock.update("a",Anchor(5100,now,true,.5f))
        assertEquals(6000L,clock.read())
        repeat(216) {
            val last=clock.read()
            now+=10
            assertTrue(clock.read()>=last)
        }
        assertEquals(6180L,clock.read())
    }
    @Test fun jitterIsGentleAndLargeJumpIsImmediate() {
        clock.update("a",Anchor(0,now,true))
        now+=1000
        clock.update("a",Anchor(1060,now,true))
        now+=16
        assertTrue(abs(clock.read()-1016L)<=3)
        clock.update("a",Anchor(2000,now,true))
        assertEquals(2000L,clock.read())
    }
    @Test fun resumeRelocatesEvenWhenPositionRepeats() {
        clock.update("a",Anchor(700,now,true))
        now+=350
        clock.update("a",Anchor(700,now-350,false))
        assertEquals(1050L,clock.read())
        now+=800
        clock.update("a",Anchor(700,now-100,true))
        assertEquals(800L,clock.read())
    }
    @Test fun invalidOrStaleSessionStampDoesNotAdvanceTheNewSong() {
        val gate=SessionAnchors()
        val old=Anchor(88000,now-2000,true)
        assertEquals(old,gate.accept(old,now,false))
        assertEquals(-1L,gate.accept(old.copy(duration=40000),now,true).position)
        assertEquals(-1L,gate.accept(old,now,false).position)
        val staleZero=Anchor(0,now-4000,true)
        gate.accept(staleZero,now,false)
        assertEquals(-1L,gate.accept(staleZero,now,true).position)
        val first=gate.accept(Anchor(32,now-12,true),now,false)
        clock.update("next",first)
        assertEquals(44L,clock.read())
        for(stamp in listOf(-1L,0L,now+1,1_800_000_000_000L))
            assertEquals(0L,gate.accept(old.copy(stamp=stamp),now,false).stamp)
    }
    @Test fun permissionFlowDoesNotUsePostAsListenerGrant() {
        assertTrue(needsNotificationPrompt(Access.SYNC,true,false))
        assertFalse(needsNotificationPrompt(Access.SYNC,false,false))
        assertFalse(needsNotificationPrompt(Access.SYNC,true,true))
        assertTrue(needsNotificationPrompt(Access.OVERLAY,true,true))
        assertFalse(needsNotificationPrompt(Access.OVERLAY,false,false))
    }
    @Test fun syncWaitsForActualPlayingTitle() {
        val paused=Source("p","player",Metadata("Track"),Anchor(0,now,false),Capabilities(),true,now)
        val playing=paused.copy(key="q",notified=false,anchor=Anchor(-1,0,true))
        assertNull(nowPlaying(listOf(paused,playing.copy(meta=Metadata())),now))
        assertEquals(playing,nowPlaying(listOf(paused,playing),now))
    }
    @Test fun releaseOnlyAutomaticUpdate() {
        assertTrue(checkAtStartup(false,false))
        assertFalse(checkAtStartup(true,false))
        assertFalse(checkAtStartup(false,true))
    }
    @Test fun offsetsPersistPerPlayerWithoutChangingLegacyLocalValue() {
        val legacy=Profile(JsonObject().apply { addProperty("lyricOffset",50) },Library())
        val base=legacy.preferences()
        assertEquals(0,base.display.offsetFor(NETEASE))
        val changed=base.display.adjustOffset(NETEASE,-100).adjustOffset(NETEASE,-50)
            .adjustOffset("com.tencent.qqmusic",100)
        val saved=legacy.withPreferences(base.copy(display=changed)).preferences().display
        assertEquals(-150,saved.offsetFor(NETEASE))
        assertEquals(100,saved.offsetFor("com.tencent.qqmusic"))
        assertEquals(50,saved.offsetFor(null))
        assertEquals(0,saved.adjustOffset(NETEASE,null).offsetFor(NETEASE))
        assertEquals(0,saved.offsetFor("sample"))
        assertEquals(-10000,saved.adjustOffset(NETEASE,-10000).offsetFor(NETEASE))
        assertEquals(50,saved.adjustOffset(NETEASE,null).offsetFor(null))
    }
    @Test fun offsetCaptionAndSeekingUseTheSameDirection() {
        for (ms in listOf(-150,0,150)) {
            val d=Display(lyricOffset=ms)
            assertEquals(1000L,d.lyricTime(d.audioTime(1000)))
        }
        assertEquals("提前 150 ms",offsetLabel(-150))
        assertEquals("延后 150 ms",offsetLabel(150))
        assertEquals("0 ms",offsetLabel(0))
    }
    @Test fun directoryPrefersZhAndFallsBackToTrans() {
        val files=mapOf("lrc" to "[00:00]morning","trans.lrc" to "[00:00]早上")
        fun translation(zh: String)=`fun`.asogi.utatomo.media.local.pairedVersions(files+("zh.lrc" to zh))
            .single().lines().single().translation
        assertEquals("清晨",translation("[00:00]清晨"))
        assertEquals("早上",translation("  "))
    }
    @Test fun savedSampleUsesCurrentNameWithoutRenamingOtherTracks() {
        val saved=track("旧版示例","Utatomo",uri=SAMPLE)
        assertEquals("Utatomo · 体验示例",saved.libraryTitle)
        assertEquals("旧版示例",track(saved.title,saved.artist,uri="content://music/1").libraryTitle)
    }
    @Test fun automaticSearchRejectsOnlyObviousMismatches() {
        fun candidate(name: String,ms: Long)=Song("1",name,"artist",duration=ms)
        assertFalse(plausibleMatch("Utatomo · 体验示例",40000,candidate("另一首歌",39800)))
        assertFalse(plausibleMatch("晨光",40000,candidate("晨光",212000)))
        assertTrue(plausibleMatch("晨光",200000,candidate("晨光 Morning Light (Live feat. A)",207000)))
        assertTrue(plausibleMatch("朝の光 (曙光)",0,candidate("朝の光",230000)))
        assertTrue(plausibleMatch("朝の光",187000,candidate("朝の光・ライブ",0)))
    }
    @Test fun realYrcReplacesEmbeddedLrcButTruncatedAndMislabelledVersionsDoNot() {
        val lrc="[00:00]新しい道"
        val embedded=lyricVersions(mapOf("lrc" to lrc)).single().copy(id="embedded")
        val yrc="[0,4000](0,1000,0)新(1000,1000,0)し(2000,1000,0)い(3000,1000,0)道"
        fun choice(text: String)=upgradeEmbedded(embedded,lyricVersions(mapOf("yrc" to text,
            "tlyric" to "[00:00]新的路"))).first()
        assertEquals(4,choice(yrc).lines().single().words.size)
        assertEquals("新的路",choice(yrc).lines().single().translation)
        assertEquals(embedded,choice(yrc.substringBefore("(1000")))
        assertEquals(embedded,choice(lrc))
    }
    @Test fun hidingCantoneseCannotExposeJapaneseGuessesOrDropEnglish() {
        val english=Token("sun","sʌn","en")
        val line=Line("光sun",tokens=listOf(Token("光","ひかり","ja"),english),
            cantoneseTokens=listOf(Token("光","gwong1","zh"),english))
        assertEquals(listOf("","sʌn"),line.visible(Display()).displayTokens.map { it.reading })
        assertEquals("gwong1",line.visible(Display(cantonese=true)).displayTokens.first().reading)
        assertEquals("ひかり · hikari",Candidate("ひかり","辞典","hikari").label())
    }
}
