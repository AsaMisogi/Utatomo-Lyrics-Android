package `fun`.asogi.utatomo.media.external

import android.os.SystemClock
import kotlin.math.*

enum class Accuracy { SYNCED, ESTIMATED, UNTIMED }
data class Anchor(val position: Long, val stamp: Long, val playing: Boolean, val speed: Float = 1f,
                  val duration: Long = 0)
data class Loop(val a: Long, val b: Long) {
    init { require(a>=0 && b>a && b-a>=100) { "循环区间至少 100 毫秒" } }
}

// 所有时间均来自 elapsedRealtime（含休眠），绝不拿墙上时间与系统播放锚相减。
class PlaybackClock(private val time: ()->Long = SystemClock::elapsedRealtime) {
    private var previous: Anchor? = null
    private var identity = ""
    private var position = 0.0
    private var sample = 0L
    private var error = 0.0
    private var calibrated = false
    var accuracy = Accuracy.UNTIMED
        private set
    private fun value(now: Long): Double {
        val a=previous ?: return 0.0
        val elapsed=if (a.playing && accuracy!=Accuracy.UNTIMED) (now-sample).coerceAtLeast(0) else 0L
        // 小抖动低通滤掉；中等误差限时匀速追回，不留指数长尾。
        // 向后校正时至少留出 1.2 倍的行进时间，半速播放也不会倒退。
        val drift=abs(error)
        val speed=a.speed.toDouble()
        val correction=when {
            drift==0.0 -> 0.0
            drift<=60 -> error*(1-exp(-elapsed/maxOf(320.0,2*drift/abs(speed))))
            else -> {
                val window=if(error*speed<0) maxOf(180.0,1.2*drift/abs(speed))
                    else (1.2*drift).coerceIn(180.0,600.0)
                error*minOf(1.0,elapsed/window)
            }
        }
        return (position+elapsed*speed+correction)
            .coerceIn(0.0,if (a.duration>0) a.duration.toDouble() else Double.MAX_VALUE)
    }
    fun read()=value(time()).toLong()
    fun calibrate(ms: Long) {
        sample=time(); position=ms.coerceAtLeast(0).toDouble(); error=0.0
        calibrated=true; accuracy=Accuracy.ESTIMATED
    }
    fun reset() {
        previous=null; identity=""; calibrated=false; accuracy=Accuracy.UNTIMED
        position=0.0; error=0.0
    }
    fun update(key: String, raw: Anchor, force: Boolean = false) {
        val now=time()
        val fresh=raw.stamp in 1..now
        val a=raw.copy(speed=raw.speed.takeIf { it.isFinite() && abs(it)<=16 && it!=0f } ?: 1f)
        val old=previous.takeIf { identity==key }
        if (!force && a==old) return
        if (old!=null && !force && fresh && old.stamp in 1..now && a.stamp<old.stamp && a.playing==old.playing) return
        val predicted=if (old!=null) value(now) else 0.0
        val repeated=old!=null && old.position==a.position && !force
        val stuck=repeated && a.playing && old.playing && a.stamp!=old.stamp
        val target=a.position.toDouble() + if (a.playing && fresh) (now-a.stamp)*a.speed.toDouble() else 0.0
        if (old==null) calibrated=false
        val resume=a.playing && old?.playing==false
        val jump=force || old==null || old.position<0 || resume || !a.playing || abs(target-predicted)>900
        position=predicted
        error=0.0
        when {
            a.position<0 -> accuracy=if (calibrated || (old!=null && accuracy!=Accuracy.UNTIMED)) Accuracy.ESTIMATED else Accuracy.UNTIMED
            stuck || (repeated && calibrated) -> accuracy=Accuracy.ESTIMATED
            repeated && !resume -> Unit // 暂停 / 缓冲复用旧位置，保持当前画面。
            else -> {
                calibrated=false
                accuracy=if (fresh) Accuracy.SYNCED else Accuracy.ESTIMATED
                if (jump) position=target else if (a.playing) error=target-predicted
            }
        }
        previous=a; identity=key; sample=now
    }
}

// 发出 seek 后只有更新过的真实快照才能确认成功。不能用本地外推值伪造成功。
class ExternalLoop {
    enum class Decision { WAIT, SEEK, CANCEL }
    private var pending: Long? = null
    private var stamp=0L
    private var failures=0
    fun tick(loop: Loop, anchor: Anchor, position: Long, now: Long): Decision {
        val sent=pending
        if (sent!=null) {
            if (anchor.stamp>stamp && anchor.stamp>=sent && anchor.position in maxOf(0,loop.a-300)..minOf(loop.a+1200,loop.b-1)) {
                pending=null; failures=0
            } else {
                if (now-sent<1500) return Decision.WAIT
                pending=null
                if (++failures>=3) return Decision.CANCEL
            }
        }
        if (!anchor.playing || position<loop.b) return Decision.WAIT
        pending=now; stamp=anchor.stamp
        return Decision.SEEK
    }
}
