package `fun`.asogi.utatomo.media.local

import `fun`.asogi.utatomo.media.external.Anchor
import `fun`.asogi.utatomo.media.external.Loop
import `fun`.asogi.utatomo.ui.MainActivity
import android.app.PendingIntent
import android.content.*
import android.os.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.Closeable

const val SAMPLE = "asset:///samples/practice.wav"
internal const val BIND_PLAYER = "utatomo.local.PLAYER"
data class LocalSnapshot(val generation: Long,val anchor: Anchor,val playWhenReady: Boolean,
                         val loop: Loop?,val failure: PlaybackException?=null,val ended: Boolean=false,val discontinuity: Boolean=false)

// 服务与协调器同进程、共用主 Looper。系统媒体按钮仍走标准 MediaSession，
// 高频循环只在服务内部执行，不依赖 Activity、IPC 轮询或 Compose 帧率。
class UtatomoMediaService : MediaSessionService() {
    inner class LocalBinder : Binder() { val service get() = this@UtatomoMediaService }
    private lateinit var session: MediaSession
    private lateinit var player: ExoPlayer
    private val handler=Handler(Looper.getMainLooper())
    var observer: ((LocalSnapshot)->Unit)?=null
    private var generation=-1L
    private var loop: Loop?=null
    private var lastSent=0L
    private var repeatTask: Runnable?=null

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply {
            setSmallIcon(`fun`.asogi.utatomo.R.drawable.ic_stat_utatomo)
        })
        player=ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT,true)
            setHandleAudioBecomingNoisy(true)
            volume=.8f
            addListener(object: Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) { schedule(true,events.contains(Player.EVENT_POSITION_DISCONTINUITY)) }
            })
        }
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        session=MediaSession.Builder(this,player).setSessionActivity(open).build()
        addSession(session)
    }
    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action==BIND_PLAYER) LocalBinder() else super.onBind(intent)
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    private fun matches(g: Long) = g==generation && player.currentMediaItem?.mediaId==g.toString()
    private fun schedule(force: Boolean=false,discontinuity: Boolean=false) {
        repeatTask?.let(handler::removeCallbacks)
        val g=generation
        if (!matches(g)) return
        val p=player
        val duration=p.duration.coerceAtLeast(0)
        if (duration>0 && (loop?.b ?: 0)>duration) loop=null
        val range=loop
        val ended=p.playbackState==Player.STATE_ENDED
        if (range!=null && p.playWhenReady && (ended || p.isPlaying && p.currentPosition>=range.b)) {
            // 曲尾可能先收到 ENDED，再到达下一次 20ms 轮询；两条路径只消费同一代循环。
            loopSeek(range,g)
            return
        }
        val now=SystemClock.elapsedRealtime()
        if (force || now-lastSent>=200) {
            lastSent=now
            observer?.invoke(LocalSnapshot(g,Anchor(p.currentPosition,now,p.isPlaying,p.playbackParameters.speed,duration),
                p.playWhenReady,loop,p.playerError,ended,discontinuity))
        }
        if (p.isPlaying && matches(g)) {
            val delay=if (range==null) 200L else ((range.b-p.currentPosition)/p.playbackParameters.speed).toLong().coerceIn(1,20)
            repeatTask=Runnable { if (matches(g)) schedule() }.also { handler.postDelayed(it,delay) }
        }
    }
    private fun loopSeek(range: Loop,g: Long) {
        if (!matches(g) || loop!=range) return
        player.seekTo(range.a)
        player.play()
    }
    fun load(g: Long,uri: String,title: String,artist: String,play: Boolean) {
        require(uri==SAMPLE || uri.startsWith("content://"))
        generation=-1
        repeatTask?.let(handler::removeCallbacks)
        loop=null
        player.pause()
        player.setMediaItem(MediaItem.Builder().setUri(uri).setMediaId(g.toString())
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).build()).build())
        generation=g
        player.prepare()
        player.playWhenReady=play
        schedule(true)
    }
    fun setLoop(value: Loop?,restart: Boolean=false) {
        require(value==null || player.duration<=0 || value.b<=player.duration)
        loop=value
        if (value!=null && restart) seekAndPlay(value.a)
        else if (value!=null && player.currentPosition !in value.a until value.b) seek(value.a)
        schedule(true)
    }
    fun setVolume(percent: Int) { player.volume=percent.coerceIn(0,100)/100f }
    fun speed(rate: Float) { require(rate in .5f..1.5f); player.playbackParameters=PlaybackParameters(rate,1f) }
    fun seek(ms: Long) {
        // ENDED 仍可能保留 playWhenReady；纯定位不应让已结束的音轨重新发声。
        if (player.playbackState==Player.STATE_ENDED) player.pause()
        val target=ms.coerceIn(0,player.duration.takeIf { it>0 } ?: Long.MAX_VALUE)
        if (loop?.let { target !in it.a until it.b }==true) loop=null
        player.seekTo(target)
        schedule(true)
    }
    fun seekAndPlay(ms: Long) { seek(ms); player.play() }
    fun pause() = player.pause()
    fun play() {
        if (player.playbackState==Player.STATE_ENDED) player.seekTo(loop?.a ?: 0)
        if (player.playbackState==Player.STATE_IDLE) player.prepare()
        player.play()
    }
    fun clear() {
        generation=-1; loop=null
        repeatTask?.let(handler::removeCallbacks)
        player.pause(); player.clearMediaItems(); player.stop()
    }
    override fun onDestroy() {
        observer=null
        handler.removeCallbacksAndMessages(null)
        generation=-1
        session.release()
        player.release()
        super.onDestroy()
    }
}

// 不创建第二个媒体会话、不抢音频焦点。重复点击从头响，不叠加实例。
class ChimePlayer(context: Context): Closeable {
    private val sound=ExoPlayer.Builder(context.applicationContext).build().apply {
        setAudioAttributes(AudioAttributes.DEFAULT,false)
        volume=.8f
        setMediaItem(MediaItem.fromUri("asset:///chime.wav"))
        prepare()
    }
    fun play() { sound.seekTo(0); sound.play() }
    override fun close()=sound.release()
}
