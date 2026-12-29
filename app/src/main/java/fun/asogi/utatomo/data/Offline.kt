package `fun`.asogi.utatomo.data

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.kanji.Dictionary
import `fun`.asogi.utatomo.core.language.*
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*

object AndroidSql : OpenSql {
    override fun open(file: File, readOnly: Boolean): Sql {
        val flags = if (readOnly) SQLiteDatabase.OPEN_READONLY else SQLiteDatabase.CREATE_IF_NECESSARY
        val db = SQLiteDatabase.openDatabase(file.path,null,flags or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        return object : Sql {
            override fun query(sql: String, args: List<String>) = db.rawQuery(sql,args.toTypedArray()).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(List(cursor.columnCount) { cursor.getString(it) })
                }
            }
            override fun execute(sql: String, args: List<Any?>) = db.execSQL(sql,args.toTypedArray())
            override fun close() = db.close()
        }
    }
}

private fun Context.mapAsset(name: String) = assets.openFd("dict/"+name).use { fd ->
    // APK 内的资源不是独立文件；映射必须加上它在 APK 中的起始偏移。
    FileInputStream(fd.fileDescriptor).channel.use { channel ->
        channel.map(FileChannel.MapMode.READ_ONLY,fd.startOffset,fd.declaredLength)
    }
}

fun Context.dictionary(): Dictionary {
    val dir = noBackupFilesDir
    val db = File(dir,"kanji-20261212-index1.db")
    if (!db.isFile) {
        val tmp = File.createTempFile("kanji-",".tmp",dir)
        try {
            assets.open("dict/kanji_jmdict.db").use { src -> tmp.outputStream().use { src.copyTo(it) } }
            Files.move(tmp.toPath(),db.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
        } finally { tmp.delete() }
    }
    return Dictionary(AndroidSql.open(db,true))
}

fun Context.annotator(dictionary: Dictionary, initial: Overrides = Overrides(), save: (Overrides) -> Unit = {}): Annotator =
    Annotator(CmuDict(mapAsset("cmudict.bin")),JyutpingTrie(mapAsset("jyutping.bin")),dictionary,
        corrections(assets.open("reading-corrections.json").bufferedReader().use { it.readText() }),initial,save)
