package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.kanji.Dictionary
import `fun`.asogi.utatomo.core.language.*
import `fun`.asogi.utatomo.core.model.*
import java.io.File
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.sql.DriverManager

// JDBC 只参与 JVM 测试，APK 使用系统 SQLite。用实际产物而不是字典桩。
object Jdbc : OpenSql {
    override fun open(file: File, readOnly: Boolean): Sql {
        val db = DriverManager.getConnection("jdbc:sqlite:"+file.toURI().toASCIIString()+if (readOnly) "?mode=ro" else "")
        return object : Sql {
            override fun query(sql: String, args: List<String>) = db.prepareStatement(sql).use { s ->
                args.forEachIndexed { i,a -> s.setString(i+1,a) }
                s.executeQuery().use { rows ->
                    buildList { while (rows.next()) add(List(rows.metaData.columnCount) { rows.getString(it+1) }) }
                }
            }
            override fun execute(sql: String, args: List<Any?>) {
                db.prepareStatement(sql).use { s ->
                    args.forEachIndexed { i,a -> s.setObject(i+1,a) }
                    s.execute()
                }
            }
            override fun close() = db.close()
        }
    }
}

val assets = File("src/main/assets")
val sql by lazy { Jdbc.open(assets.resolve("dict/kanji_jmdict.db"),true) }
val dictionary by lazy { Dictionary(sql) }
private fun map(name: String) = FileInputStream(assets.resolve("dict/"+name)).channel.use {
    it.map(FileChannel.MapMode.READ_ONLY,0,it.size())
}
val cmu by lazy { CmuDict(map("cmudict.bin")) }
val yue by lazy { JyutpingTrie(map("jyutping.bin")) }
fun engine(initial: Overrides = Overrides(), save: (Overrides) -> Unit = {}) =
    Annotator(cmu,yue,dictionary,corrections(assets.resolve("reading-corrections.json").readText()),initial,save)
fun Annotator.line(text: String, reading: String = "", scope: String = "test") =
    enrich(listOf(Line(text,1000,pronunciation=reading)),scope).single()
