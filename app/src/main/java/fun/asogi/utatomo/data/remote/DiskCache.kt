package `fun`.asogi.utatomo.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.security.MessageDigest

// 键与桌面版按 UTF-8 做相同的 SHA-256。清空时提升代次，旧请求不得把内容再写回来。
class DiskCache(private val dir: File) {
    private val allowed = Regex("""(?:netease|translation)-[\p{L}\p{N}_-]+\.json""")
    @Volatile var epoch = 0L
        private set
    fun file(ns: String, key: String): File {
        require(ns.matches(Regex("[a-z0-9-]+")))
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir,"$ns-$name." + if (ns=="cover") "img" else "json")
    }
    @Synchronized internal fun read(f: File, limit: Int): ByteArray? =
        if (f.isFile && f.length() in 1..limit.toLong()) f.readBytes() else null

    @Synchronized internal fun put(f: File, bytes: ByteArray, generation: Long) {
        if (epoch!=generation) return
        dir.mkdirs()
        val tmp=File.createTempFile("save-",".tmp",dir)
        try {
            tmp.outputStream().use { it.write(bytes); it.fd.sync() }
            Files.move(tmp.toPath(),f.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
        } finally { tmp.delete() }
    }
    @Synchronized fun size() = dir.listFiles().orEmpty().sumOf { it.length() }
    @Synchronized fun clear() {
        epoch++
        dir.listFiles().orEmpty().filter { it.isFile }.forEach { check(it.delete() || !it.exists()) }
    }
    @Synchronized fun export() = dir.listFiles().orEmpty().filter { allowed.matches(it.name) }.mapNotNull {
        runCatching { "cache/"+it.name to JsonParser.parseString(it.readText()) }.getOrNull()
    }.toMap()
    @Synchronized fun restore(records: Map<String,JsonElement>) {
        epoch++
        records.forEach { (k,value) ->
            val name=k.removePrefix("cache/")
            require(allowed.matches(name))
            put(File(dir,name),value.toString().toByteArray(),epoch)
        }
    }
}
