package `fun`.asogi.utatomo.media.external

import android.content.*
import android.graphics.Bitmap
import android.media.session.PlaybackState.*
import android.net.Uri
import `fun`.asogi.utatomo.core.lyrics.*
import com.google.gson.JsonElement

const val NETEASE = "com.netease.cloudmusic"
internal fun isExternalPlayer(pkg: String, own: String) =
    pkg!=own && pkg!="fun.asogi.utatomo" && pkg!="fun.asogi.utatomo.debug"

// getApplicationLabel 在应用未声明名称时可能直接返回包名。
private val packageLabel=Regex("""[A-Za-z]\w*(\.[A-Za-z]\w*)+""")
internal fun playerName(pkg: String,label: ()->CharSequence?) = when(pkg) {
    NETEASE -> "网易云音乐"
    "com.tencent.qqmusic" -> "QQ音乐"
    "com.kugou.android" -> "酷狗音乐"
    "com.apple.android.music" -> "Apple Music"
    "com.spotify.music" -> "Spotify"
    else -> runCatching { label()?.toString()?.trim() }.getOrNull()
        ?.takeUnless { it.isBlank() || it==pkg || packageLabel.matches(it) } ?: "手机音乐"
}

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
// 元数据可能先到，紧接着的通知刷新仍读到上一首的 PlaybackState。
// 暂时不发布旧时间轴；等到新位置或新时间戳后直接用新锚定位。
internal class SessionAnchors {
    private var last: Anchor?=null
    private var waiting=false
    fun accept(raw: Anchor,now: Long,changed: Boolean): Anchor {
        val a=raw.copy(stamp=raw.stamp.takeIf { it in 1..now } ?: 0L)
        val same=last?.let { it.position==a.position && it.stamp==a.stamp }==true
        waiting=same && (waiting || changed) && (a.position>0 || a.position==0L && a.stamp>0 && a.stamp<now)
        last=a
        return if(waiting) a.copy(position=-1,stamp=0) else a
    }
}

data class Source(val key: String,val pkg: String,val meta: Metadata,val anchor: Anchor,val capabilities: Capabilities,
                  val notified: Boolean,val active: Long,val appName: String="手机音乐",val artwork: Bitmap?=null) {
    val identity get() = key+"\u001f"+meta.mediaId.ifEmpty { meta.title+"\u001f"+meta.artist }
}
internal const val MAX_EMBEDDED=65536

private fun JsonElement?.stringValue() = this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
    ?.asString?.trim().orEmpty()

// S() 的 lyric 可缺省；I0() 才补齐原文。只解一层，不对残缺或二次转义的 JSON 做猜测性替换。
internal fun extractEmbeddedLyric(raw: String,songTitle: String,artist: String): String? {
    if (raw.length !in 1..MAX_EMBEDDED) return null
    val text=raw.trim().removePrefix("\uFEFF").trimStart()
    val obj=if (text.startsWith('{')) lyricObject(text) else null
    fun clean(value: String)=cleanLyricRows(value,embedded=true)?.joinToString("\n")
    if (obj==null) return clean(text) // 包括以独立 JSON 署名行开头的普通 LRC。
    val name=obj["songName"].stringValue()
    if (name.isNotEmpty() && songTitle.isNotBlank() && !sameTitle(name,songTitle)) return null
    val singer=obj["artist"].stringValue()
    if (singer.isNotEmpty() && artist.isNotBlank() && !compatibleArtist(artist,singer)) return null
    return listOf("yrc","lyric","lrc","tlyric").firstNotNullOfOrNull { key ->
        val field=obj[key]
        val value=if (field!=null && field.isJsonObject) field.asJsonObject["lyric"] else field
        value.stringValue().takeIf { it.isNotEmpty() }?.let(::clean)
    }
}

private fun String.safeField()=trim().takeUnless {
    '\n' in it || '\r' in it || looksLikeMetadata(it) || hasLyricTime(it)
}.orEmpty()

fun resolveMeta(pkg: String, raw: Metadata, note: Metadata?, old: Metadata?,lyricInfo: String=""): Metadata {
    val cloud=pkg==NETEASE
    val id=if (cloud) neteaseId(raw.mediaId) else raw.mediaId.take(256)
    val sameId=id.isNotBlank() && id==old?.mediaId
    val primary=raw.title.safeField()
    val display=raw.displayTitle.safeField()
    val notified=note?.title.orEmpty().safeField()
    val artist=raw.artist.safeField().ifBlank { note?.artist.orEmpty().safeField() }
    // 只用包装字段在两个现有标题之间消歧，不能从上一首的残留 JSON 创建一首歌。
    fun confirmsPrimary()=sequenceOf(lyricInfo,raw.lyric)
        .filter { it.length<=MAX_EMBEDDED && it.startsWith('{') }
        .any { sameTitle(primary,lyricObject(it)?.get("songName").stringValue()) }
    // G0 会把当前句写进 TITLE，部分 ROM 则改 DISPLAY_TITLE。优先稳定 ID 和有旁证的标题。
    val title=when {
        !cloud -> primary.ifBlank { display }
        sameId && old.title.isNotBlank() && (old.displayTitle.isNotBlank() || display.isBlank()) -> old.title
        display.isBlank() || primary==display -> primary
        primary.isNotBlank() && (primary==notified || display==raw.lyric ||
            id.isBlank() && primary==old?.title && artist==old.artist || confirmsPrimary()) -> primary
        else -> display
    }.ifBlank { notified }
    val sameTrack=sameId || (id.isBlank() && old?.mediaId=="" && title.isNotBlank() &&
        title==old.title && artist==old.artist && (raw.duration<=0 || old.duration<=0 || raw.duration==old.duration))
    val full=if (cloud) extractEmbeddedLyric(raw.lyric,title,artist)
        ?: extractEmbeddedLyric(lyricInfo,title,artist) else null
    val lyric=when {
        !cloud -> ""
        sameTrack -> full ?: old.lyric
        else -> full.orEmpty()
    }
    return Metadata(title,display,artist,raw.album.safeField().ifBlank { note?.album.orEmpty().safeField() },
        raw.duration.coerceAtLeast(0),id,lyric)
}

fun nowPlaying(sources: List<Source>,now: Long) =
    choose(sources.filter { it.anchor.playing && it.meta.title.isNotBlank() },null,now)

fun choose(sources: List<Source>, locked: String?, now: Long): Source? =
    sources.firstOrNull { it.key==locked } ?: sources.maxWithOrNull(compareBy<Source>(
        { it.anchor.playing && it.anchor.position>=0 && it.anchor.stamp>0 && now-it.anchor.stamp in 0..15000 },
        { it.notified },{ it.active }))
