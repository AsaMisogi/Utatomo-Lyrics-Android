package `fun`.asogi.utatomo.media.external

import android.content.*
import android.media.session.PlaybackState.*
import android.net.Uri

const val NETEASE = "com.netease.cloudmusic"
fun neteaseId(s: String?) = s?.takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) }.orEmpty()
fun Context.openNetease(songId: String): Boolean {
    val id=neteaseId(songId)
    require(id.isNotEmpty())
    fun open(url: String, pkg: String?) = try {
        startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
    return open("orpheus://song/$id?switch=true",NETEASE) || open("https://music.163.com/song?id=$id",null)
}

data class Capabilities(val play: Boolean=false,val pause: Boolean=false,val previous: Boolean=false,
                        val next: Boolean=false,val seek: Boolean=false,val speed: Boolean=false)
fun capabilities(actions: Long, api: Int): Capabilities {
    fun has(bit: Long)=actions and bit != 0L
    return Capabilities(has(ACTION_PLAY or ACTION_PLAY_PAUSE),has(ACTION_PAUSE or ACTION_PLAY_PAUSE),
        has(ACTION_SKIP_TO_PREVIOUS),has(ACTION_SKIP_TO_NEXT),has(ACTION_SEEK_TO),
        api>=31 && has(ACTION_SET_PLAYBACK_SPEED))
}

data class Metadata(val title: String="",val displayTitle: String="",val artist: String="",val album: String="",
                    val duration: Long=0,val mediaId: String="",val lyric: String="")
data class Source(val key: String,val pkg: String,val meta: Metadata,val anchor: Anchor,val capabilities: Capabilities,
                  val notified: Boolean,val active: Long) {
    val identity get() = key+"\u001f"+meta.mediaId.ifEmpty { meta.title+"\u001f"+meta.artist }
}
fun resolveMeta(pkg: String, raw: Metadata, note: Metadata?, old: Metadata?): Metadata {
    val cloud=pkg==NETEASE
    val id=if (cloud) neteaseId(raw.mediaId) else raw.mediaId.take(256)
    val sameId=id.isNotBlank() && id==old?.mediaId
    // 部分网易云版本把当前句写进 TITLE；DISPLAY_TITLE、真实 ID 和整份歌词优先。
    val title=if (cloud && sameId && old.displayTitle.isNotBlank()) old.title
        else if (cloud) raw.displayTitle.ifBlank {
        if (sameId) old.title.ifBlank { raw.title } else raw.title
    } else raw.title.ifBlank { raw.displayTitle }
    val full=raw.lyric.takeIf { cloud && it.length<=65536 && ('\n' in it || it.count { c -> c=='[' }>=2) }
    return Metadata(title.ifBlank { note?.title.orEmpty() },raw.displayTitle,
        raw.artist.ifBlank { note?.artist.orEmpty() },raw.album.ifBlank { note?.album.orEmpty() },
        raw.duration.coerceAtLeast(0),id,full ?: if (sameId || (id.isBlank() && title==old?.title)) old.lyric else "")
}

fun choose(sources: List<Source>, locked: String?, now: Long): Source? =
    sources.firstOrNull { it.key==locked } ?: sources.maxWithOrNull(compareBy<Source>(
        { it.anchor.playing && it.anchor.position>=0 && it.anchor.stamp>0 && now-it.anchor.stamp in 0..15000 },
        { it.notified },{ it.active }))
