package `fun`.asogi.utatomo.media.local

import `fun`.asogi.utatomo.core.backup.Track
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.data.storage.track
import android.content.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

data class AudioFile(val track: Track, val lyrics: Map<String,Uri> = emptyMap())

class AudioFiles(private val app: Context) {
    private val resolver=app.contentResolver
    private val extensions=setOf("mp3","flac","wav","m4a","ogg","opus","aac","mp4","webm","amr")
    fun readable(value: String): Boolean = value==SAMPLE || runCatching {
        val uri=Uri.parse(value)
        uri.scheme=="content" && resolver.openFileDescriptor(uri,"r")?.use { true }==true
    }.getOrDefault(false)

    private fun grant(uri: Uri) {
        require(uri.scheme=="content")
        resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    suspend fun pick(uri: Uri, persist: Boolean=true) = withContext(Dispatchers.IO) {
        if (persist) grant(uri)
        require(readable(uri.toString()))
        val name=DocumentFile.fromSingleUri(app,uri)?.name.orEmpty()
        AudioFile(track(name.substringBeforeLast('.').ifBlank { "本地音频" },uri=uri.toString()))
    }
    suspend fun directory(tree: Uri) = withContext(Dispatchers.IO) {
        grant(tree)
        scan(tree)
    }
    private suspend fun scan(tree: Uri): List<AudioFile> = withContext(Dispatchers.IO) {
        val children=requireNotNull(DocumentFile.fromTreeUri(app,tree)).listFiles()
            .filter { it.isFile }.mapNotNull { f -> f.name?.let { it to f.uri } }
        val index=children.associate { it.first.lowercase() to it.second }
        children.mapNotNull { (name,uri) ->
            ensureActive()
            if (name.substringAfterLast('.').lowercase() !in extensions) return@mapNotNull null
            val base=name.substringBeforeLast('.')
            val sidecars=listOf("yrc","lrc","txt","zh.lrc","trans.lrc").mapNotNull { ext ->
                index[base.lowercase()+"."+ext]?.let { ext to it }
            }.toMap()
            AudioFile(track(base,uri=uri.toString()),sidecars)
        }.sortedBy { it.track.title }
    }
    // 从历史或桌面备份重新打开：仅复用已经授予的树权限，不能猜测 content URI 的父目录。
    suspend fun reopen(track: Track): AudioFile = withContext(Dispatchers.IO) {
        val uri=Uri.parse(track.path)
        require(track.source=="local" && readable(track.path)) { "文件不可读，请重新定位" }
        if (DocumentsContract.isTreeUri(uri)) {
            val tree=DocumentsContract.buildTreeDocumentUri(uri.authority,DocumentsContract.getTreeDocumentId(uri))
            val hasGrant=resolver.persistedUriPermissions.any { it.isReadPermission && it.uri==tree }
            if (hasGrant) {
                val found=scan(tree).firstOrNull { it.track.path==track.path }
                if (found!=null) return@withContext found.copy(track=track)
            }
        }
        AudioFile(track)
    }
    fun metadata(file: AudioFile): Track {
        val t=file.track
        val reader=MediaMetadataRetriever()
        try {
            reader.setDataSource(app,Uri.parse(t.path))
            fun field(k: Int)=reader.extractMetadata(k).orEmpty().take(512)
            return t.copy(title=field(MediaMetadataRetriever.METADATA_KEY_TITLE).ifBlank { t.title },
                artist=field(MediaMetadataRetriever.METADATA_KEY_ARTIST),album=field(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                duration=field(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull() ?: t.duration)
        } finally { reader.release() }
    }
    fun text(uri: Uri): String = requireNotNull(resolver.openInputStream(uri)).use { src ->
        val bytes=ByteArrayOutputStream()
        val buffer=ByteArray(8192)
        while (true) {
            val n=src.read(buffer)
            if (n<0) break
            require(bytes.size()+n<=4*1024*1024)
            bytes.write(buffer,0,n)
        }
        readText(bytes.toByteArray())
    }
    fun versions(file: AudioFile): List<Version> {
        if (file.track.path==SAMPLE) {
            fun asset(ext: String)=app.assets.open("samples/practice.$ext").use { readText(it.readBytes()) }
            return lyricVersions(mapOf("lrc" to asset("lrc"),"tlyric" to asset("zh.lrc")))
        }
        val data=file.lyrics.mapNotNull { (k,u) -> runCatching { k to text(u) }.getOrNull() }.toMap()
        return pairedVersions(data)
    }
}

internal fun pairedVersions(data: Map<String,String>): List<Version> {
    val zh=data["zh.lrc"]?.takeIf { it.isNotBlank() } ?: data["trans.lrc"]
    return listOf("yrc","lrc","txt").flatMap { key ->
        val value=data[key] ?: return@flatMap emptyList()
        val field=if (key=="yrc") key else "lrc"
        lyricVersions(mapOf(field to value,"ytlrc" to zh,"tlyric" to zh)).map { it.copy(id=key,label="本地 · $key") }
    }
}
