package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.language.Overrides
import com.google.gson.*
import org.junit.Assert.*
import `fun`.asogi.utatomo.update.*
import org.junit.Test
import java.io.File
import java.util.zip.*

class BackupTest {
    private val scratch = File("build").apply { mkdirs() }
    private val backup = Backup(Jdbc,scratch)
    private val golden = File("src/test/resources/desktop-0130.zip")

    @Test fun realDesktopRoundtrip() {
        val original = backup.read(golden)
        val line = Line("朝の光",0)
        val scope = "netease:42"
        assertEquals("あさ/のひかり",original.segment(scope,line,0)?.kana)
        val song = original.library.tracks.single()
        assertTrue(song.inLibrary && !song.favorite)
        assertNull(song.lastPlayed)
        assertEquals("cloud:42",original.library.playlistTracks.single().trackKey)
        assertEquals(123,original.display["nudgeMs"].asInt)
        assertEquals(DesktopSource.MIRROR,original.desktopSource)
        assertEquals(DesktopSource.AUTO,original.copy(updates=null).desktopSource)
        assertEquals("あかり",engine(original.readings()).enrich(listOf(line),scope).single().tokens.last().reading)
        val edit = Edit(parts=listOf(Part("朝",0),Part("の光",reading="のひかり")),cuts=listOf(1),notes=listOf("换气"))
        val updated = original.withSegment(scope,line,0,edit)
        val output = scratch.resolve("roundtrip.zip")
        backup.write(output,updated)
        val loaded = backup.read(output)
        assertEquals(updated,loaded)
        assertEquals("朝/の光",loaded.segment(scope,line,0)?.original)
        assertTrue(loaded.practice!!.has("imports"))
        assertTrue(loaded.cache["cache/translation-abc.json"]!!.isJsonArray)
        assertEquals("compat",loaded.settings!!["renderMode"].asString)
    }

    @Test fun sparseFilesAndPortablePaths() {
        val track = Track("local:c:\\歌曲.wav","local","C:\\歌曲.wav","","首歌","歌手","",2000,"首歌",true,1,5,false)
        val p = Profile(JsonObject(),Library(listOf(track))).withReadings(Overrides(mapOf("光" to "ひかり")))
        val f = scratch.resolve("sparse.zip")
        backup.write(f,p)
        assertEquals(p,backup.read(f))
        assertThrows(IllegalArgumentException::class.java) {
            backup.write(f,p.copy(cache=mapOf("../outside.json" to JsonNull.INSTANCE)))
        }
        assertEquals(p,backup.read(f))
    }

    @Test fun rejectsDuplicatesSizeAndBadCrc() {
        // 只改金样的 ZIP 元数据，不分配 512 MiB 测试文件。
        fun reject(change: (java.nio.ByteBuffer,Int) -> Unit) {
            val data = golden.readBytes()
            val b = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val central = b.getInt(data.size-6)
            assertEquals(0x02014b50,b.getInt(central))
            change(b,central)
            val archive = scratch.resolve("bad-header.zip")
            archive.writeBytes(data)
            assertThrows(Exception::class.java) { backup.read(archive) }
        }
        reject { b,p -> b.putInt(p+24,512*1024*1024+1) }
        reject { b,p -> b.putInt(p+16,b.getInt(p+16) xor 1) }
        reject { b,p ->
            val text = b.array().decodeToString(p,b.capacity())
            assertTrue("updates.json" in text)
            val old = "updates.json".toByteArray()
            val new = "desktop.json".toByteArray()
            for (i in 0..b.capacity()-old.size) if (old.indices.all { b.get(i+it)==old[it] })
                new.copyInto(b.array(),i)
        }
    }

    @Test fun rejectsMalformedArchives() {
        val files = ZipFile(golden).use { z -> z.entries().asSequence().associate { it.name to z.getInputStream(it).readBytes() } }
        fun reject(entries: Map<String,ByteArray>) {
            val f = scratch.resolve("invalid.zip")
            ZipOutputStream(f.outputStream()).use { z ->
                entries.forEach { (name,bytes) -> z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            }
            assertThrows(Exception::class.java) { backup.read(f) }
        }
        for (bad in listOf("../outside.json","cache/netease-../bad.json","ignored.mp3","cache\\netease-3.json"))
            reject(files+(bad to "{}".toByteArray()))
        for (bad in listOf("[]","null","{bad:1}","{} {}","{\"a\":NaN}"))
            reject(files+("practice.json" to bad.toByteArray()))
        reject(files+("updates.json" to byteArrayOf(-1)))
        reject(files-"library.sqlite3")
        reject(files-"manifest.json")
        reject(files+("manifest.json" to """{"format":"utatomo/2","display":{}}""".toByteArray()))
        reject(files+("manifest.json" to """{"format":"utatomo/1","display":[]}""".toByteArray()))
        reject(files+("library.sqlite3" to "broken".toByteArray()))
        val db = scratch.resolve("wrong.db")
        db.writeBytes(files.getValue("library.sqlite3"))
        Jdbc.open(db,false).use { it.execute("PRAGMA user_version=1") }
        reject(files+("library.sqlite3" to db.readBytes()))
        Jdbc.open(db,false).use { it.execute("PRAGMA user_version=2"); it.execute("ALTER TABLE tracks RENAME COLUMN search TO missing") }
        reject(files+("library.sqlite3" to db.readBytes()))
    }
}
