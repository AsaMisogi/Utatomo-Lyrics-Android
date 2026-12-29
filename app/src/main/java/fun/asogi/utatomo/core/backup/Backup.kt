package `fun`.asogi.utatomo.core.backup

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.language.Overrides
import `fun`.asogi.utatomo.core.editing.*
import com.google.gson.*
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.util.zip.*

private const val DB = "library.sqlite3"
private const val MANIFEST = "manifest.json"
private val names = setOf("practice.json","song-overrides.json","overrides.json","desktop.json","settings.json","updates.json")
private val cacheName = Regex("""cache/(?:netease|translation)-[\p{L}\p{N}_-]+\.json""")
private const val MAX = 512L*1024*1024

// 原样保留未映射的桌面偏好、导入歌词、缓存（包括数组）。不根据备份内容修改系统设置。
data class Profile(
    val display: JsonObject, val library: Library,
    val practice: JsonObject? = null, val songOverrides: JsonObject? = null, val overrides: JsonObject? = null,
    val desktop: JsonObject? = null, val settings: JsonObject? = null, val updates: JsonObject? = null,
    val cache: Map<String,JsonElement> = emptyMap(),
) {
    fun readings(): Overrides {
        fun map(o: JsonObject?) = o?.entrySet().orEmpty().associate { (k,v) ->
            require(v.isJsonPrimitive && v.asJsonPrimitive.isString)
            k to v.asString
        }
        return Overrides(map(overrides),map(songOverrides))
    }

    fun withReadings(value: Overrides): Profile {
        fun encode(map: Map<String,String>) = JsonObject().apply { map.forEach { (k,v) -> addProperty(k,v) } }
        return copy(overrides = encode(value.global),songOverrides = encode(value.scoped))
    }

    fun segment(scope: String, line: Line, index: Int): Edit? {
        val obj = practice?.getAsJsonObject("segments")?.getAsJsonObject(segmentKey(scope,line,index)) ?: return null
        // 原始稿可能来自旧版三栏编辑器。缺省字段按桌面语义处理，而非反射生成空值。
        fun JsonObject.str(key: String): String? = get(key)?.let {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isString); it.asString
        }
        fun integer(v: JsonElement): Int {
            require(v.isJsonPrimitive && v.asJsonPrimitive.isNumber)
            return v.asString.toInt()
        }
        val parts = obj.getAsJsonArray("parts")?.map {
            val p = it.asJsonObject
            Part(requireNotNull(p.str("text")),p["origin"]?.let(::integer),p.str("reading"),p.str("roman"))
        }
        val notes = obj.getAsJsonArray("notes")?.map {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isString); it.asString
        }
        return editFields(line,Edit(obj.str("original").orEmpty(),obj.str("kana").orEmpty(),obj.str("roman").orEmpty(),
            obj["clearText"]?.asBoolean ?: false,parts,obj.str("readingSystem") ?: "default",
            obj.getAsJsonArray("cuts")?.map(::integer).orEmpty(),notes))
    }

    fun withSegment(scope: String, line: Line, index: Int, edit: Edit): Profile {
        val out = practice?.deepCopy() ?: JsonObject()
        val saved = out.getAsJsonObject("segments") ?: JsonObject().also { out.add("segments",it) }
        val key = segmentKey(scope,line,index)
        val e = editFields(line,edit)
        if (e == Edit()) saved.remove(key) else saved.add(key,JsonObject().apply {
            addProperty("original",e.original); addProperty("kana",e.kana); addProperty("roman",e.roman)
            if (e.clearText) addProperty("clearText",true)
            e.notes?.let { add("notes",JsonArray().apply { it.forEach { s -> add(s) } }) }
            e.parts?.let { parts ->
                addProperty("readingSystem",e.readingSystem)
                add("cuts",JsonArray().apply { e.cuts.forEach { add(it) } })
                add("parts",JsonArray().apply {
                    for (part in parts) add(JsonObject().apply {
                        addProperty("text",part.text)
                        part.origin?.let { addProperty("origin",it) }
                        part.reading?.let { addProperty("reading",it) }
                        part.roman?.let { addProperty("roman",it) }
                    })
                })
            }
        })
        return copy(practice = out)
    }
}

private fun parse(stream: InputStream): JsonElement {
    val reader = JsonReader(InputStreamReader(stream,Charsets.UTF_8.newDecoder()))
    reader.strictness = Strictness.STRICT
    require(reader.peek() != JsonToken.END_DOCUMENT)
    val value = JsonParser.parseReader(reader)
    require(reader.peek() == JsonToken.END_DOCUMENT)
    return value
}

class Backup(private val open: OpenSql, private val scratch: File) {
    private fun <T> temporary(action: (File) -> T): T {
        val directory = Files.createTempDirectory(scratch.toPath(),"utatomo-").toFile()
        try { return action(File(directory,DB)) }
        finally { directory.deleteRecursively() }
    }

    fun read(file: File): Profile = temporary { db ->
        val json = mutableMapOf<String,JsonElement>()
        ZipFile(file).use { zip ->
            val seen = mutableSetOf<String>()
            var remaining = MAX
            for (entry in zip.entries().asSequence()) {
                val name = entry.name
                val cache = cacheName.matches(name)
                require(name == MANIFEST || name == DB || name in names || cache) { "备份包含未知文件" }
                require(seen.add(name) && entry.size in 0..remaining) { "重复条目或超过 512 MB" }
                remaining -= entry.size
                // 只写固定的临时文件，不将 ZIP 内文件名拼接到路径。实际解压长度也必须受限。
                val crc = CRC32()
                val target = if (name == DB) db else File(db.parentFile,"record.json")
                zip.getInputStream(entry).use { input ->
                    target.outputStream().buffered().use { dst ->
                        var count = 0L
                        val buffer = ByteArray(16384)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            require(count <= entry.size)
                            crc.update(buffer,0,n)
                            dst.write(buffer,0,n)
                        }
                        require(count == entry.size && crc.value == entry.crc) { "备份条目损坏" }
                    }
                }
                if (name != DB) {
                    val value = target.inputStream().buffered().use(::parse)
                    require(cache || value.isJsonObject) { "配置文件必须是 JSON 对象" }
                    json[name] = value
                }
            }
        }
        val manifest = json[MANIFEST]?.asJsonObject
        require(manifest?.get("format") == JsonPrimitive("utatomo/1") && manifest["display"]?.isJsonObject == true && db.isFile) {
            "不是完整的 Utatomo 备份"
        }
        Profile(manifest.getAsJsonObject("display"),readLibrary(db,open),
            json["practice.json"]?.asJsonObject,json["song-overrides.json"]?.asJsonObject,
            json["overrides.json"]?.asJsonObject,json["desktop.json"]?.asJsonObject,
            json["settings.json"]?.asJsonObject,json["updates.json"]?.asJsonObject,json.filterKeys(cacheName::matches))
    }

    fun write(target: File, profile: Profile) = temporary { db ->
        require(profile.cache.keys.all(cacheName::matches))
        writeLibrary(db,open,profile.library)
        val out = Files.createTempFile(target.absoluteFile.toPath().parent,".backup-",".tmp")
        try {
            ZipOutputStream(Files.newOutputStream(out).buffered()).use { zip ->
                var remaining = MAX-db.length()
                require(remaining >= 0)
                zip.putNextEntry(ZipEntry(DB))
                db.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                fun add(name: String, json: JsonElement?) {
                    if (json == null) return
                    val bytes = json.toString().toByteArray()
                    remaining -= bytes.size
                    require(remaining >= 0) { "备份超过 512 MB" }
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                add(MANIFEST,JsonObject().apply { addProperty("format","utatomo/1"); this.add("display",profile.display) })
                add("practice.json",profile.practice)
                add("song-overrides.json",profile.songOverrides)
                add("overrides.json",profile.overrides)
                add("desktop.json",profile.desktop)
                add("settings.json",profile.settings)
                add("updates.json",profile.updates)
                profile.cache.forEach(::add)
            }
            Files.move(out,target.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
            Unit
        } finally { Files.deleteIfExists(out) }
    }
}
