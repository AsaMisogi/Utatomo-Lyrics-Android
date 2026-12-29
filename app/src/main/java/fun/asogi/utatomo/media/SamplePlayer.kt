package `fun`.asogi.utatomo.media

import `fun`.asogi.utatomo.utatomo
import android.content.Context
import java.io.Closeable

// 保留样谱调用入口，不再创建第二个 ExoPlayer。后台会话由 MediaSessionService 管理。
class SamplePlayer(context: Context) : Closeable {
    private val player=context.utatomo.playback.also { it.sample() }
    val position get()=player.position
    val playing get()=player.playing
    fun seek(ms: Long)=player.seek(ms)
    fun pause()=player.pause()
    fun toggle()=player.toggle()
    override fun close()=pause()
}
