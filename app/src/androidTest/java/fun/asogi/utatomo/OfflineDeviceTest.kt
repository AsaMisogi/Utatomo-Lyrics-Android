package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.core.export.*
import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.core.model.Line
import `fun`.asogi.utatomo.data.*
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream

// 覆盖 JVM 的 JDBC/Java2D 无法验证的 Android 运行时路径。
class OfflineDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun packagedAssetsAndSystemSQLite() {
        context.dictionary().use { dictionary ->
            assertEquals("明日",dictionary.search("明日").entries.first().text)
            assertTrue(dictionary.search("sora").entries.any { it.text == "空" })
            // 报告热查询耗时，但不把主机负载当作功能断言。
            val times = List(40) { i ->
                val q = listOf("明日","生","sora","あす")[i%4]
                kotlin.system.measureNanoTime { assertTrue(dictionary.search(q).total > 0) } / 1000
            }.sorted()
            android.util.Log.i("DictionaryTest","40 searches: median="+times[19]+" us, p95="+times[37]+" us")
            val a = context.annotator(dictionary)
            val ja = a.enrich(parseLyrics("知って")).single()
            assertEquals(listOf("shi","tte"),ja.tokens.map { it.romaji })
            val yue = a.enrich(listOf(Line("開會我會唱歌"))).single().displayTokens
            assertEquals("wui2",yue[1].reading)
            assertEquals("wui5",yue[3].reading)
            assertEquals("ˈlaɪt",a.annotate("light").single().reading)
        }
    }

    @Test fun nativePngAndPagedArchive() {
        val painter = AndroidPainter()
        val score = captureScore(parseLyrics("朝の光\n我會唱歌\nSing"),"Utatomo · 体验示例","Utatomo")
        val single = buildExport(score,Options("png"),painter)
        val image = BitmapFactory.decodeByteArray(single.bytes,0,single.bytes.size)
        assertEquals(960,image.width)
        assertNotEquals(image.getPixel(0,0), image.let { bitmap ->
            (54..170).flatMap { x -> (54..106).map { y -> bitmap.getPixel(x,y) } }.min()
        })
        image.recycle()
        val long = buildExport(score.copy(lines=List(50){ score.lines }.flatten()),Options("png"),painter)
        assertEquals("zip",long.extension)
        ZipInputStream(long.bytes.inputStream()).use { zip ->
            var count = 0
            while (zip.nextEntry != null) {
                val page = BitmapFactory.decodeStream(zip)
                assertEquals(2048,page.height)
                page.recycle()
                count++
            }
            assertTrue(count > 1)
        }
    }

    @Test fun nativeBackup() {
        val db = Backup(AndroidSql,context.cacheDir)
        val target = File(context.cacheDir,"native.zip")
        val track = Track("cloud:42","cloud","","42","晨光","Utatomo","",40000,"晨光",false,1,null,true)
        val data = Profile(JsonObject(),Library(listOf(track)))
        try {
            db.write(target,data)
            assertEquals(data,db.read(target))
        } finally { target.delete() }
    }
}
