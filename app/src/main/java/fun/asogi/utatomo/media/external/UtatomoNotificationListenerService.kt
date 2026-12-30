package `fun`.asogi.utatomo.media.external

import android.app.Notification
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.*
import android.os.*
import android.view.KeyEvent
import android.service.notification.*
import kotlinx.coroutines.flow.*

data class Connections(val connected: Boolean=false, val sources: List<Source> = emptyList())
enum class Command { PLAY, PAUSE, PREVIOUS, NEXT, SEEK, SPEED }

internal fun MediaMetadata?.sessionMeta(pkg: String,note: Metadata?,old: Metadata?): Metadata {
    // 超限丢弃整个字段，不截出一个看似正常的 JSON 前缀，也不从路径读取文件。
    fun read(key: String,max: Int=512)=runCatching {
        this?.getText(key)?.takeIf { it.length<=max }?.toString()?.trim()
    }.getOrNull().orEmpty()
    fun number(key: String)=runCatching { this?.getLong(key) }.getOrNull() ?: 0L
    val mediaId=read(MediaMetadata.METADATA_KEY_MEDIA_ID).ifBlank {
        number(MediaMetadata.METADATA_KEY_MEDIA_ID).takeIf { it>0 }?.toString().orEmpty()
    }
    val cloud=pkg==NETEASE
    val raw=Metadata(read(MediaMetadata.METADATA_KEY_TITLE),read(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
        read(MediaMetadata.METADATA_KEY_ARTIST).ifBlank { read(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) }
            .ifBlank { read(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) },
        read(MediaMetadata.METADATA_KEY_ALBUM),number(MediaMetadata.METADATA_KEY_DURATION),mediaId,
        if (cloud) read("android.media.metadata.LYRIC",MAX_EMBEDDED) else "")
    return resolveMeta(pkg,raw,note,old,if (cloud) read("lyricInfo",MAX_EMBEDDED) else "")
}

// 只用系统会话已交付的小图，不访问第三方 URI，不把图片写入曲库或日志。
internal fun MediaMetadata.sessionArtwork()=listOf(MediaMetadata.METADATA_KEY_ALBUM_ART,
    MediaMetadata.METADATA_KEY_ART,MediaMetadata.METADATA_KEY_DISPLAY_ICON).firstNotNullOfOrNull { key ->
    runCatching { getBitmap(key)?.takeIf { !it.isRecycled && it.width in 1..2048 && it.height in 1..2048 } }.getOrNull()
}

// 只把可展示的投影交给协调器，token、Controller 和通知生命周期始终留在监听服务中。
object ExternalSessions {
    internal val changes=MutableStateFlow(Connections())
    val state=changes.asStateFlow()
    internal var service: UtatomoNotificationListenerService? = null
    fun send(key: String, command: Command, value: Long = 0) =
        service?.send(key,command,value)==true
}

class UtatomoNotificationListenerService : NotificationListenerService() {
    private val manager by lazy { getSystemService(MediaSessionManager::class.java)!! }
    private val sessions=linkedMapOf<MediaSession.Token,Entry>()
    private val listener=MediaSessionManager.OnActiveSessionsChangedListener { sync(it.orEmpty()) }
    private val handler=Handler(Looper.getMainLooper())
    private inner class Entry(val controller: MediaController): MediaController.Callback() {
        val key=controller.packageName+":"+java.util.UUID.randomUUID()
        // 每个会话只查询一次，不在播放进度回调或重组时访问 PackageManager。
        private val appName=playerName(controller.packageName) {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(controller.packageName,0))
        }
        private val anchors=SessionAnchors()
        var source: Source?=null
        var notificationKey: String?=null
        var note: Metadata?=null
        private var metadata: MediaMetadata?=null
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh(true)
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            this.metadata=metadata
            refresh(false)
        }
        override fun onSessionDestroyed() {
            if (sessions[controller.sessionToken]===this) {
                sessions.remove(controller.sessionToken); controller.unregisterCallback(this); publish()
            }
        }
        fun refresh(activity: Boolean) {
            if (sessions[controller.sessionToken]!==this) return
            try {
                val p=controller.playbackState
                if (source==null) metadata=controller.metadata
                val pkg=controller.packageName
                val prior=source?.meta
                val meta=if (activity && prior!=null) prior else metadata.sessionMeta(pkg,note,prior)
                val anchor=Anchor(p?.position ?: -1,p?.lastPositionUpdateTime ?: 0,p?.state==PlaybackState.STATE_PLAYING,
                    p?.playbackSpeed ?: 1f,meta.duration)
                val now=SystemClock.elapsedRealtime()
                val changed=prior!=null && when {
                    meta.mediaId.isNotEmpty() && prior.mediaId.isNotEmpty() -> prior.mediaId!=meta.mediaId
                    else -> prior.title.isNotBlank() && meta.title.isNotBlank() &&
                        (prior.title!=meta.title || prior.artist.isNotBlank() && meta.artist.isNotBlank() && prior.artist!=meta.artist)
                }
                val last=if (activity || source==null || changed) now else source!!.active
                source=Source(key,pkg,meta,anchors.accept(anchor,now,changed),
                    capabilities(p?.actions ?: 0,Build.VERSION.SDK_INT),note!=null,last,appName,metadata?.sessionArtwork())
            } catch (_: RuntimeException) { source=null } // 会话死亡、权限撤销或厂商 Bundle 异常。
            publish()
        }
    }
    private fun publish() {
        if (ExternalSessions.service===this && !syncing)
            ExternalSessions.changes.value=Connections(true,sessions.values.mapNotNull { it.source })
    }
    private var syncing=false
    private fun sync(list: List<MediaController>) {
        if (ExternalSessions.service!==this) return
        // 一轮重建完成后再发布，避免未选中的临时来源误记入历史。
        syncing=true
        try { replaceSessions(list) } finally { syncing=false; publish() }
    }
    private fun replaceSessions(list: List<MediaController>) {
        val active=list.filter { isExternalPlayer(it.packageName,packageName) }.associateBy { it.sessionToken }
        (sessions.keys-active.keys).forEach {
            val entry=sessions.remove(it)!!
            entry.controller.unregisterCallback(entry)
        }
        for ((token,c) in active) if (token !in sessions) {
            val entry=Entry(c)
            sessions[token]=entry
            try { c.registerCallback(entry,handler); entry.refresh(true) }
            catch (_: RuntimeException) { sessions.remove(token) }
        }
        runCatching { activeNotifications?.forEach(::onNotificationPosted) }
    }
    override fun onListenerConnected() {
        disconnect()
        ExternalSessions.service=this
        val component=ComponentName(this,javaClass)
        try {
            manager.addOnActiveSessionsChangedListener(listener,component,handler)
            sync(manager.getActiveSessions(component))
        } catch (_: SecurityException) { disconnect() }
    }
    @Suppress("DEPRECATION")
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!isExternalPlayer(sbn.packageName,packageName)) return
        // 顺序是隐私边界：先匹配当前会话 token 和发件包，再读三项媒体字段，不读正文大段或消息列表。
        try {
            val extras=sbn.notification.extras
            val token=if (Build.VERSION.SDK_INT>=33) extras.getParcelable(Notification.EXTRA_MEDIA_SESSION,MediaSession.Token::class.java)
                else extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
            val entry=sessions[token ?: return] ?: return
            if (entry.controller.packageName!=sbn.packageName) return
            fun field(key: String)=extras.getCharSequence(key)?.take(512)?.toString().orEmpty()
            entry.note=Metadata(field(Notification.EXTRA_TITLE),artist=field(Notification.EXTRA_TEXT),album=field(Notification.EXTRA_SUB_TEXT))
            entry.notificationKey=sbn.key
            entry.refresh(false)
        } catch (_: RuntimeException) { /* 忽略非标准 Parcelable，不记录原文。 */ }
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        sessions.values.firstOrNull { it.notificationKey==sbn.key }?.apply {
            note=null; notificationKey=null; refresh(false)
        }
    }
    internal fun send(key: String, cmd: Command, value: Long): Boolean {
        val entry=sessions.values.firstOrNull { it.key==key } ?: return false
        val state=entry.source ?: return false
        val caps=state.capabilities
        return try {
            if (cmd==Command.PLAY || cmd==Command.PAUSE) {
                val actions=entry.controller.playbackState?.actions ?: return false
                val bit=if (cmd==Command.PLAY) PlaybackState.ACTION_PLAY else PlaybackState.ACTION_PAUSE
                if (actions and bit==0L && actions and PlaybackState.ACTION_PLAY_PAUSE!=0L) {
                    if ((cmd==Command.PLAY)==state.anchor.playing) return true
                    val keyCode=KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    val down=entry.controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN,keyCode))
                    return entry.controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP,keyCode)) && down
                }
            }
            with(entry.controller.transportControls) {
                when(cmd) {
                    Command.PLAY -> if (caps.play) play() else return false
                    Command.PAUSE -> if (caps.pause) pause() else return false
                    Command.NEXT -> if (caps.next) skipToNext() else return false
                    Command.PREVIOUS -> if (caps.previous) skipToPrevious() else return false
                    Command.SEEK -> if (caps.seek) seekTo(value.coerceAtLeast(0)) else return false
                    Command.SPEED -> if (Build.VERSION.SDK_INT>=31 && caps.speed) setPlaybackSpeed(value/1000f) else return false
                }
            }
            true
        } catch (_: RuntimeException) { false }
    }
    private fun disconnect() {
        runCatching { manager.removeOnActiveSessionsChangedListener(listener) }
        sessions.values.forEach { it.controller.unregisterCallback(it) }
        sessions.clear()
        if (ExternalSessions.service===this) {
            ExternalSessions.service=null
            ExternalSessions.changes.value=Connections()
        }
    }
    override fun onListenerDisconnected() = disconnect()
    override fun onDestroy() { disconnect(); super.onDestroy() }
}
