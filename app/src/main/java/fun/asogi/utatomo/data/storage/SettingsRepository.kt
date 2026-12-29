package `fun`.asogi.utatomo.data.storage

import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.data.AndroidSql
import `fun`.asogi.utatomo.data.remote.DiskCache
import android.content.Context
import android.net.Uri
import androidx.annotation.Keep
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import com.google.gson.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.*
import java.util.UUID

@Keep data class Palettes(val dark: List<String> = listOf("#17181d","#f3f1f8","#c4afff"),
                          val light: List<String> = listOf("#f7f6fa","#272534","#645092"))
@Keep data class Theme(val id: String = "studio", val mode: String = "dark", val custom: Palettes = Palettes())
@Keep data class Display(
    val ruby: Boolean = true, val translation: Boolean = true, val romaji: Boolean = false,
    val cantonese: Boolean = false, val dict: Boolean = false, val size: Int = 34, val align: String = "center",
    val nudgeMs: Int = 100, val lyricOffset: Int = 0, val playOnLyricSeek: Boolean = true,
    val resumeAfterBrowse: Boolean = false, val follow: Boolean = true, val followMode: String = "advance",
    val notePosition: String = "below", val compactNotes: Boolean = false, val lyricFont: String = "",
    val theme: Theme = Theme(), val companion: String = "auto",
    val playerOffsets: Map<String,Int> = emptyMap(),
) {
    // 旧版和桌面版的 lyricOffset 留给本地音频；不把临时会话 ID 写进备份。
    fun offsetFor(source: String?)=if(source==null) lyricOffset else playerOffsets[source] ?: 0
    fun adjustOffset(source: String?,delta: Int?): Display {
        val ms=if(delta==null) 0 else (offsetFor(source)+delta).coerceIn(-10000,10000)
        return if(source==null) copy(lyricOffset=ms)
        else copy(playerOffsets=if(ms==0) playerOffsets-source else playerOffsets+(source to ms))
    }
    // 正偏移是歌词比音频更晚出现，显示用减法，反向点句定位用加法。
    fun lyricTime(position: Long)=position-lyricOffset
    fun audioTime(stamp: Long)=(stamp+lyricOffset).coerceAtLeast(0)
    fun nudgeSeconds(seconds: Double): Display {
        require(seconds in .01..60.0)
        return copy(nudgeMs=Math.round(seconds*1000).toInt())
    }
    companion object {
        val steps = listOf(50,100,500,1000,3000)
        const val RETURN_MS = 4000L
    }
}
@Keep data class OverlayStyle(
    val original: Boolean = true, val reading: Boolean = true, val roman: Boolean = false, val translation: Boolean = true,
    val shadow: Boolean = true, val stroke: Boolean = true, val ink: String = "#ffffff", val highlight: String = "#ffcd68",
    val note: String = "#a9d8ff", val trans: String = "#f4dba9", val paper: String = "#192331",
    val opacity: Int = 0, val size: Int = 31, val align: String = "center",
    val xRatio: Float = .5f, val yRatio: Float = .72f, val widthRatio: Float = .92f,
)
data class Preferences(val display: Display = Display(), val overlay: OverlayStyle = OverlayStyle(), val source: String = "auto") {
    fun checked(): Preferences {
        fun color(s: String) = s.matches(Regex("#[a-fA-F0-9]{6}"))
        val alignments = setOf("center","left","right")
        with(display) {
            require(size in 20..64 && align in alignments && nudgeMs in 10..60000 && lyricOffset in -10000..10000)
            require(playerOffsets.all { (key,ms) -> key.isNotBlank() && key.length<=256 && ms in -10000..10000 })
            require(followMode in setOf("advance","center") && notePosition in setOf("above","below"))
            require(companion in setOf("auto","still","off") && theme.id in setOf("studio","tide","amber","custom"))
            require(theme.mode in setOf("light","dark"))
            for (palette in listOf(theme.custom.light,theme.custom.dark)) require(palette.size==3 && palette.all(::color))
        }
        with(overlay) {
            require(original || reading || roman || translation) { "请至少选择一项悬浮歌词内容" }
            require(size in 18..56 && opacity in 0..100 && align in alignments)
            require(xRatio in 0f..1f && yRatio in 0f..1f && widthRatio in .25f..1f)
            require(listOf(ink,highlight,note,trans,paper).all(::color))
        }
        require(source in setOf("auto","mirror","github"))
        return this
    }
}

private val gson = Gson()
internal fun Profile.preferences(): Preferences {
    // 旧桌面偏好没有 Android 扩展字段；Gson 使用带默认值的无参构造函数。
    val d = gson.fromJson(display,Display::class.java)
    val o = desktop?.let { gson.fromJson(it,OverlayStyle::class.java) } ?: OverlayStyle()
    return Preferences(d,o,updates?.get("source")?.asString ?: "auto").checked()
}
internal fun Profile.withPreferences(p: Preferences): Profile {
    p.checked()
    fun merge(old: JsonObject?, value: Any) = (old?.deepCopy() ?: JsonObject()).apply {
        gson.toJsonTree(value).asJsonObject.entrySet().forEach { (k,v) -> add(k,v) }
    }
    return copy(display=merge(display,p.display).apply { addProperty("size",p.display.size.toString()) },
        desktop=merge(desktop,p.overlay),updates=merge(updates,mapOf("source" to p.source)))
}

// DataStore 自己以临时文件 + fsync + 替换提交。用同一个不可变 JSON 快照提交六份桌面记录，
// 避免练唱稿已经变更、读音修正却只写了一半。SQLite 始终是曲库的唯一权威数据。
private object JsonStore : Serializer<String> {
    override val defaultValue = "{}"
    override suspend fun readFrom(input: InputStream) = input.bufferedReader().readText()
    override suspend fun writeTo(t: String, output: OutputStream) { output.write(t.toByteArray()) }
}
private fun decode(text: String): Profile {
    val j = JsonParser.parseString(text).asJsonObject
    fun record(key: String) = j.getAsJsonObject("$key.json")
    return Profile(record("display") ?: JsonObject(),Library(),record("practice"),record("song-overrides"),
        record("overrides"),record("desktop"),record("settings"),record("updates"))
}
private fun encode(p: Profile) = JsonObject().apply {
    for ((k,v) in mapOf("display" to p.display,"practice" to p.practice,"song-overrides" to p.songOverrides,
        "overrides" to p.overrides,"desktop" to p.desktop,"settings" to p.settings,"updates" to p.updates))
        if (v!=null) add("$k.json",v)
}.toString()

fun Profile.imports(scope: String): List<Version> =
    practice?.getAsJsonObject("imports")?.getAsJsonArray(scope)?.map {
        val j = it.asJsonObject
        fun field(k: String) = j[k]?.asString.orEmpty()
        val text = field("text")
        Version(field("id"),field("label"),text,field("translation"),field("pronunciation"),text.sizeCp,0,
            timingIssues(parseLyrics(text)),source=field("source"))
    }.orEmpty()

fun Profile.importLyrics(scope: String, text: String, label: String, translation: String = ""): Profile {
    require(text.toByteArray().size<=4194304 && translation.toByteArray().size<=4194304 && parseLyrics(text).size in 1..3000)
    val root = practice?.deepCopy() ?: JsonObject()
    val imports = root.getAsJsonObject("imports") ?: JsonObject().also { root.add("imports",it) }
    val items = JsonArray()
    items.add(JsonObject().apply {
        addProperty("id","import:"+UUID.randomUUID()); addProperty("text",text)
        addProperty("label",label); addProperty("source",label); addProperty("translation",translation)
    })
    imports.getAsJsonArray(scope)?.let { items.addAll(it) }
    imports.add(scope,items)
    return copy(practice=root)
}

class SettingsRepository(private val context: Context, private val library: LibraryRepository,
                         private val cache: DiskCache, scope: CoroutineScope,
                         file: File=File(context.filesDir,"profile.json")) {
    private val store = DataStoreFactory.create(JsonStore,scope=scope) { file }
    private val backup = Backup(AndroidSql,context.cacheDir)
    private val lock = Mutex()
    private val mutable = MutableStateFlow(Preferences())
    val settings = mutable.asStateFlow()
    private var current: String? = null

    private suspend fun load(): Profile {
        if (current==null) {
            // 导入事务已提交但进程在偏好写入前退出：先幂等补交，再允许后续读写。
            val pending = library.pending()
            if (pending!=null) { store.updateData { pending }; library.applied() }
            current = store.data.first()
        }
        return decode(current!!).also { mutable.value=it.preferences() }
    }
    suspend fun profile() = withContext(Dispatchers.IO) { lock.withLock { load() } }
    suspend fun modify(change: (Profile)->Profile): Profile = withContext(Dispatchers.IO) {
        lock.withLock {
            val next = change(load())
            val prefs = next.preferences()
            val value = encode(next)
            withContext(NonCancellable) {
                store.updateData { value }
                current=value
                mutable.value=prefs
            }
            next
        }
    }
    suspend fun update(change: (Preferences)->Preferences) = modify { it.withPreferences(change(it.preferences())) }

    // 备份中的字体引用不代表授权。只在用户重新选择文件时持久授权，加载失败使用系统字体。
    suspend fun chooseFont(uri: Uri?) = withContext(Dispatchers.IO) {
        if (uri!=null) {
            require(uri.scheme=="content")
            val resolver=context.contentResolver
            resolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            requireNotNull(font(uri.toString())) { "字体文件不可读" }
        }
        update { it.copy(display=it.display.copy(lyricFont=uri?.toString().orEmpty())) }
    }
    suspend fun font(reference: String) = withContext(Dispatchers.IO) {
        val uri=Uri.parse(reference)
        val resolver=context.contentResolver
        if (uri.scheme!="content" || resolver.persistedUriPermissions.none { it.uri==uri && it.isReadPermission })
            return@withContext null
        runCatching {
            resolver.openFileDescriptor(uri,"r")?.use { android.graphics.Typeface.Builder(it.fileDescriptor).build() }
        }.getOrNull()
    }

    private suspend fun archive(block: suspend (File)->Unit) = withContext(Dispatchers.IO) {
        val f = File.createTempFile("profile-",".zip",context.cacheDir)
        try { lock.withLock { block(f) } } finally { f.delete() }
    }
    suspend fun exportZip(target: Uri) = archive { f ->
        val profile = load().copy(library=library.snapshot(),cache=cache.export())
        backup.write(f,profile)
        requireNotNull(context.contentResolver.openOutputStream(target,"wt")).use { out -> f.inputStream().use { it.copyTo(out) } }
    }
    suspend fun importZip(source: Uri) = archive { f ->
        requireNotNull(context.contentResolver.openInputStream(source)).use { src ->
            f.outputStream().use { out ->
                val buf=ByteArray(65536)
                var size=0L
                while (true) {
                    val n=src.read(buf)
                    if (n<0) break
                    size+=n
                    require(size<=540L*1024*1024)
                    out.write(buf,0,n)
                }
            }
        }
        val p = backup.read(f)
        p.readings()
        val prefs = p.preferences()
        p.practice?.getAsJsonObject("segments")
        p.practice?.getAsJsonObject("imports")?.keySet()?.forEach { p.imports(it) }
        val value = encode(p)
        withContext(NonCancellable) {
            library.restore(p.library,value)
            current=null
            store.updateData { value }
            library.applied()
            current=value
            mutable.value=prefs
            cache.restore(p.cache)
        }
    }
}
