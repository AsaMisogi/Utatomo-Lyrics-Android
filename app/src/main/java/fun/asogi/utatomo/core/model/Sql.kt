package `fun`.asogi.utatomo.core.model

import java.io.Closeable
import java.io.File

// 所有外部文字只作为绑定值。Android 用系统 SQLite，JVM 金样走同一套 SQL。
interface Sql : Closeable {
    fun query(sql: String, args: List<String> = emptyList()): List<List<String?>>
    fun execute(sql: String, args: List<Any?> = emptyList())
}
fun interface OpenSql { fun open(file: File, readOnly: Boolean): Sql }
