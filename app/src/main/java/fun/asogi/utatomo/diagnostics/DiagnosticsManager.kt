package `fun`.asogi.utatomo.diagnostics

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.*
import java.net.SocketTimeoutException

enum class Area { MEDIA, SESSION, LYRICS, NETWORK, STORAGE, OVERLAY, INSTALL, UPDATE, DICTIONARY }
private enum class Fault { TIMEOUT, ACCESS, INPUT, IO, STATE, OTHER }

// 写入前就丢弃 message、堆栈和自由文本。导出再次解析枚举，磁盘中混入的文本也不可信。
class DiagnosticsManager(dir: File) {
    private val active = File(dir,"faults.log")
    private val previous = File(dir,"faults.1.log")
    @Synchronized fun record(area: Area, failure: Throwable) {
        val code = when(failure) {
            is SocketTimeoutException -> Fault.TIMEOUT
            is SecurityException -> Fault.ACCESS
            is IllegalArgumentException -> Fault.INPUT
            is IOException -> Fault.IO
            is IllegalStateException -> Fault.STATE
            else -> Fault.OTHER
        }
        try {
            if (active.length()>=8192) java.nio.file.Files.move(active.toPath(),previous.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            active.appendText("${System.currentTimeMillis()} $area $code\n")
        } catch (_: IOException) { /* 磁盘已满时不递归记录错误。 */ }
    }
    @Synchronized fun report(api: Int, versionCode: Long, cacheBytes: Long): String = JsonObject().apply {
        addProperty("api",api); addProperty("versionCode",versionCode); addProperty("cacheBytes",cacheBytes)
        val list = JsonArray()
        listOf(previous,active).filter(File::isFile).flatMap { it.readLines() }.mapNotNull { line ->
            runCatching {
                val fields=line.split(" ")
                require(fields.size==3)
                JsonObject().apply {
                    addProperty("time",fields[0].toLong())
                    addProperty("area",Area.valueOf(fields[1]).name)
                    addProperty("code",Fault.valueOf(fields[2]).name)
                }
            }.getOrNull()
        }.takeLast(20).forEach(list::add)
        add("errors",list)
    }.toString()
}
