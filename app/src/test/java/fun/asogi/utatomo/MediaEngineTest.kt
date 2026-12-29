package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.media.coordinator.Playback
import `fun`.asogi.utatomo.media.external.*
import android.media.session.PlaybackState.*
import org.junit.Assert.*
import org.junit.Test

class MediaEngineTest {
    private var now=10000L
    private val clock=PlaybackClock { now }
    @Test fun delayedAnchorSpeedAndClamping() {
        clock.update("one",Anchor(1000,9000,true,1.5f,4000))
        assertEquals(2500L,clock.read())
        now+=5000
        assertEquals(4000L,clock.read())
    }
    @Test fun duplicateDoesNotRewindAndBufferFreezes() {
        val first=Anchor(1200,now,true)
        clock.update("one",first)
        now+=3300
        clock.update("one",first)
        assertEquals(4500L,clock.read())
        clock.update("one",first.copy(playing=false))
        now+=8000
        assertEquals(4500L,clock.read())
    }
    @Test fun jitterConvergesWithoutReversal() {
        clock.update("a",Anchor(1000,now,true))
        now+=800
        clock.update("a",Anchor(1400,now,true))
        assertEquals(1800L,clock.read())
        now+=500
        assertEquals(1900L,clock.read()) // 400 ms 误差已追平，原版 500 ms 后还差近 300 ms。
        clock.update("a",Anchor(300,now,true))
        assertEquals(300L,clock.read())
        clock.update("a",Anchor(9100,now,true))
        assertEquals(9100L,clock.read())
        clock.update("b",Anchor(0,now,true))
        assertEquals(0L,clock.read())
    }
    @Test fun unchangedPositionAndMissingAxis() {
        clock.update("a",Anchor(500,now,true))
        now+=1000
        clock.update("a",Anchor(500,now,true))
        assertEquals(Accuracy.ESTIMATED,clock.accuracy)
        assertEquals(1500L,clock.read())
        clock.update("b",Anchor(-1,now,true))
        assertEquals(Accuracy.UNTIMED,clock.accuracy)
        now+=1000; assertEquals(0L,clock.read())
        clock.calibrate(2000); now+=400
        clock.update("b",Anchor(-1,now,true))
        assertEquals(2400L,clock.read())
    }
    @Test fun sourcesLockNewAnchorNotificationRecency() {
        val one=Source("1","any",Metadata(),Anchor(0,0,false),Capabilities(),true,10)
        val two=one.copy(key="2",notified=false,anchor=Anchor(20,now,true))
        val three=one.copy(key="3",notified=false,active=80)
        assertEquals(three,choose(listOf(one,two,three),"3",now))
        assertEquals(two,choose(listOf(one,two,three),null,now))
        assertEquals(one,choose(listOf(one,two,three),null,now+18000))
        assertEquals(three,choose(listOf(two,three),null,now+18000))
    }
    @Test fun mediaIdsAreNotUrlsOrNegativeNumbers() {
        for (raw in listOf("0","-1","007"," 1","1a","10\n","123456789012345678901","https://music.163.com/42"))
            assertEquals("",neteaseId(raw))
        assertEquals("12345678901234567890",neteaseId("12345678901234567890"))
    }
    @Test fun changingLyricTitleDoesNotBecomeAnotherSong() {
        val raw=Metadata("第一句","晨光",mediaId="42",lyric="[00:00]朝\n[00:01]光")
        val first=resolveMeta(NETEASE,raw,null,null)
        val next=resolveMeta(NETEASE,raw.copy(title="第二句",lyric="换句"),null,first)
        assertEquals(first,next)
        val huge=raw.copy(lyric="x\n".repeat(33000))
        assertEquals("",resolveMeta(NETEASE,huge,null,null).lyric)
        assertEquals("",resolveMeta("another",raw,null,null).lyric)
        assertEquals("通知标题",resolveMeta("any",Metadata(),Metadata("通知标题"),null).title)
    }
    @Test fun actionMaskAndApiGuard() {
        val bits=ACTION_PLAY_PAUSE or ACTION_SEEK_TO or ACTION_SET_PLAYBACK_SPEED or ACTION_SKIP_TO_NEXT
        assertEquals(Capabilities(true,true,false,true,true,true),capabilities(bits,36))
        assertFalse(capabilities(bits,30).speed)
        assertEquals(Capabilities(),capabilities(0,36))
    }
    @Test fun loopMustReceiveNewAnchorThreeFailuresCancel() {
        val guard=ExternalLoop()
        val range=Loop(300,700)
        val stale=Anchor(300,now,true)
        repeat(3) {
            assertEquals(ExternalLoop.Decision.SEEK,guard.tick(range,stale,720,now))
            assertEquals(ExternalLoop.Decision.WAIT,guard.tick(range,stale,730,now+100))
            now+=1600
        }
        assertEquals(ExternalLoop.Decision.CANCEL,guard.tick(range,stale,750,now))
        assertThrows(IllegalArgumentException::class.java) { Loop(100,199) }
    }
    @Test fun epochGenerationAndRevisionGuard() {
        val old=Playback()
        assertFalse(old.copy(sourceEpoch=1).accepts(old,false))
        assertFalse(old.copy(generation=2).accepts(old,false))
        assertFalse(old.copy(scoreRevision=2).accepts(old))
        assertTrue(old.copy(scoreRevision=2).accepts(old,false))
    }
}
