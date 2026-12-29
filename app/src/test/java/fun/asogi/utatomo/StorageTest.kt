package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.data.storage.*
import `fun`.asogi.utatomo.diagnostics.*
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.*
import org.junit.rules.TemporaryFolder
import java.io.IOException

class StorageTest {
    @get:Rule val temp=TemporaryFolder()
    private val a=track("Ａ_%","Me",uri="content://old")
    private val b=track("Hello","Me",id="42")
    private val c=track("Hello","Me",externalPackage="player.any")
    private fun db()=LibraryRepository(temp.newFile(),Jdbc,{ it.startsWith("content:") && !it.endsWith("old") },
        { it.lowercase().replace("ß","ss") })

    @Test fun independentLimitsAndHistoryDoNotEvictFavorites() = db().use { repo ->
        repo.add(listOf(a)); repo.favorite(a.key,true); repo.played(a)
        for (i in 1..502) {
            repo.played(track("L$i",uri="content://$i"))
            repo.played(track("E$i",externalPackage="p"))
        }
        val page=repo.query()
        assertEquals(1000,page.total)
        assertEquals(50,page.tracks.size)
        assertEquals(mapOf("local" to 500,"cloud" to 500),page.recentCounts)
        assertEquals("E502",page.tracks.first().title)
        assertNull(repo.get(a.key).lastPlayed)
        assertTrue(repo.get(a.key).favorite)
        repo.played(track("E88",externalPackage="p"))
        assertEquals("E88",repo.query().tracks.first().title)
        repo.clearHistory("local")
        assertEquals(500,repo.query().total)
    }
    @Test fun heartOffAndRemovalPreserveDifferentThings() = db().use { repo ->
        val id=repo.createPlaylist("混合")
        repo.add(listOf(a,b,c),id)
        repo.played(a); repo.favorite(a.key,true); repo.favorite(a.key,false)
        assertTrue(repo.get(a.key).inLibrary)
        assertFalse(repo.get(a.key).favorite)
        repo.favorite(a.key,true); repo.remove(a.key)
        assertFalse(repo.get(a.key).inLibrary)
        assertFalse(repo.get(a.key).favorite)
        assertEquals(2,repo.query("playlist",id=id).total)
        assertEquals(1,repo.query().total)
    }
    @Test fun duplicateNamesSearchAndOrdering() = db().use { repo ->
        val id=repo.createPlaylist(" Ｓtraße ")
        assertThrows(IllegalArgumentException::class.java) { repo.createPlaylist("strasse") }
        repo.add(listOf(a,b,c),id)
        repo.rename(id,"L")
        repo.reorder(id,listOf(c.key,a.key,b.key))
        assertEquals(listOf(c.key,a.key,b.key),repo.query("playlist",id=id).tracks.map { it.key })
        assertEquals(a.key,repo.query("library",query="me a_%").tracks.single().key)
        assertEquals(0,repo.query("library",query="He%").total)
        repo.membership(id,c.key,false)
        repo.deletePlaylist(id)
        assertEquals(3,repo.query("library").total)
    }
    @Test fun relinkMergesReferencesAndLatestTimestamp() = db().use { repo ->
        val id=repo.createPlaylist("One")
        val replacement=track("New",uri="content://new")
        repo.add(listOf(a,replacement),id)
        repo.favorite(a.key,true); repo.played(replacement); repo.played(a)
        val last=repo.get(a.key).lastPlayed
        assertTrue(a.key in repo.query().unavailable)
        val next=repo.relink(a.key,replacement.path)
        assertEquals(last,repo.get(next).lastPlayed)
        assertTrue(repo.get(next).favorite)
        assertEquals(1,repo.query("playlist",id=id).total)
        assertTrue(repo.query().unavailable.isEmpty())
    }
    @Test fun resolvingCloudIdDoesNotMergeUnrelatedPlayer() = db().use { repo ->
        val missing=track("Hello","Me")
        repo.add(listOf(missing,c)); repo.favorite(missing.key,true)
        repo.played(b)
        assertEquals(2,repo.query("library").total)
        assertTrue(repo.get(b.key).favorite)
        assertFalse(repo.get(c.key).favorite)
    }
    @Test fun desktopRestoreTransactionAndPractice() = db().use { repo ->
        val p=Backup(Jdbc,temp.root).read(java.io.File("src/test/resources/desktop-0130.zip"))
        val updated=p.withPreferences(p.preferences().copy(display=p.preferences().display.copy(lyricOffset=-10000)))
            .importLyrics("netease:42","[00:01]明日","导入")
        assertEquals("mirror",updated.preferences().source)
        assertEquals(-10000,updated.preferences().display.lyricOffset)
        assertEquals("导入",updated.imports("netease:42").first().label)
        val text="🎵".repeat(66000)
        repo.restore(p.library,text)
        assertEquals(text,repo.pending())
        assertEquals(p.library,repo.snapshot())
        assertThrows(Exception::class.java) { repo.restore(p.library.copy(tracks=p.library.tracks+p.library.tracks),"invalid") }
        assertEquals(p.library,repo.snapshot())
        repo.applied()
        assertNull(repo.pending())
    }
    @Test fun diagnosticsNoOriginalTextEvenOnDisk() {
        val logs=DiagnosticsManager(temp.root)
        repeat(420) { logs.record(Area.NETWORK,IOException("content://path/secret https://foo 歌词 通知 行$it")) }
        temp.root.resolve("faults.log").appendText("1 NETWORK /bad/path\n2 OTHER IO\n")
        val report=logs.report(36,10000,120)
        assertEquals(20,JsonParser.parseString(report).asJsonObject.getAsJsonArray("errors").size())
        assertFalse(Regex("content|http|path|歌词|通知|secret").containsMatchIn(report))
        assertFalse(temp.root.listFiles()!!.any { it.readText().contains("secret") })
        assertTrue(temp.root.resolve("faults.1.log").isFile)
    }

    @Test fun positiveOffsetDelaysLyricsAndAdvancesSeekTarget() {
        val display=Display(lyricOffset=500)
        assertEquals(500L,display.lyricTime(1000))
        assertEquals(1500L,display.audioTime(1000))
        assertEquals(10,display.nudgeSeconds(.01).nudgeMs)
        assertEquals(60000,display.nudgeSeconds(60.0).nudgeMs)
        assertThrows(IllegalArgumentException::class.java) { display.nudgeSeconds(60.01) }
        assertThrows(IllegalArgumentException::class.java) { Preferences(display.copy(size=65)).checked() }
    }
}
