package `fun`.asogi.utatomo.data.storage

import `fun`.asogi.utatomo.core.backup.*
import `fun`.asogi.utatomo.core.model.*
import java.io.Closeable
import java.io.File
import java.text.Normalizer
import java.util.UUID

// 任意播放器仍属于桌面版的 cloud 桶。无 ID 时将包名计入身份，绝不假造网易云 ID。
fun track(title: String, artist: String = "", album: String = "", duration: Long = 0,
          uri: String = "", id: String = "", externalPackage: String = ""): Track {
    require(id.isEmpty() || id.matches(Regex("[1-9][0-9]{0,19}")))
    val source = if (uri.isEmpty()) "cloud" else "local"
    val key = when {
        uri.isNotEmpty() -> "local:$uri"
        id.isNotEmpty() -> "cloud:$id"
        else -> (if (externalPackage.isEmpty() || externalPackage == "com.netease.cloudmusic") "cloud-meta:"
                 else "external:$externalPackage:") + listOf(title,artist,album).joinToString("\u001f")
    }
    return Track(key,source,uri,id,title,artist,album,duration.coerceAtLeast(0),"",false,0,null,false)
}

data class LibraryPage(val tracks: List<Track>, val total: Int, val page: Int,
                       val playlists: List<Playlist>, val playlistCounts: Map<String,Int>,
                       val recentCounts: Map<String,Int>, val unavailable: Set<String>)

// 所有写操作以一次事务为界。最低 API 26 不依赖新版 SQLite 的 ON CONFLICT DO UPDATE。
class LibraryRepository(file: File, open: OpenSql, private val readable: (String)->Boolean,
                        private val fold: (String)->String = { android.icu.lang.UCharacter.foldCase(it,true) }) : Closeable {
    private val db = open.open(file,false)
    private fun norm(s: String) = fold(Normalizer.normalize(s,Normalizer.Form.NFKC))
    private fun exec(sql: String, vararg args: Any?) = db.execute(sql,args.toList())
    private fun rows(sql: String, vararg args: String) = db.query(sql,args.toList())
    private fun scalar(sql: String, vararg args: String) = rows(sql,*args).firstOrNull()?.first()
    @Synchronized private fun <T> write(action: ()->T): T {
        exec("BEGIN")
        try {
            val result = action()
            exec("COMMIT")
            return result
        } catch (e: Throwable) {
            exec("ROLLBACK")
            throw e
        }
    }
    init {
        try {
            exec("PRAGMA foreign_keys=ON")
            write {
                when (scalar("PRAGMA user_version")) {
                    "0" -> createTables(db)
                    "1" -> {
                        exec("ALTER TABLE tracks ADD COLUMN inLibrary INTEGER NOT NULL DEFAULT 0")
                        exec("UPDATE tracks SET inLibrary=1 WHERE favorite=1 OR key IN (SELECT trackKey FROM playlist_tracks)")
                    }
                    "2" -> Unit
                    else -> error("请升级 Utatomo 以读取新版曲库")
                }
                exec("PRAGMA user_version=2")
                // 仅在跨 SQLite / DataStore 的导入尚未落盘时存在记录，不导出此表。
                exec("CREATE TABLE IF NOT EXISTS pending_profile(id INTEGER PRIMARY KEY, json TEXT NOT NULL)")
            }
        } catch (e: Throwable) { db.close(); throw e }
    }
    @Synchronized fun snapshot() = snapshotLibrary(db)
    @Synchronized fun listsFor(key: String): Map<Playlist,Boolean> =
        rows("""SELECT p.id,p.name,p.nameKey,p.created,m.trackKey FROM playlists p
            LEFT JOIN playlist_tracks m ON m.playlistId=p.id AND m.trackKey=? ORDER BY p.created,p.id""",key)
            .associate { Playlist(it[0]!!,it[1]!!,it[2]!!,it[3]!!.toLong()) to (it[4]!=null) }
    internal fun restore(library: Library, json: String) = write {
        exec("DELETE FROM playlist_tracks")
        exec("DELETE FROM playlists")
        exec("DELETE FROM tracks")
        insertLibrary(db,library)
        // 分片避免 Android CursorWindow 对大段歌词、表情字符的单行长度限制。
        exec("DELETE FROM pending_profile")
        val bytes=json.toByteArray()
        for (i in bytes.indices step 131072) {
            exec("INSERT INTO pending_profile VALUES(?,?)",i,java.util.Base64.getEncoder().encodeToString(bytes.copyOfRange(i,minOf(bytes.size,i+131072))))
        }
    }
    @Synchronized internal fun pending() = rows("SELECT json FROM pending_profile ORDER BY id")
        .takeIf { it.isNotEmpty() }?.let { parts ->
            val out=java.io.ByteArrayOutputStream()
            parts.forEach { out.write(java.util.Base64.getDecoder().decode(it.first()!!)) }
            out.toString("UTF-8")
        }
    internal fun applied() = write { exec("DELETE FROM pending_profile") }

    private fun decode(r: List<String?>) = Track(r[0]!!,r[1]!!,r[2]!!,r[3]!!,r[4]!!,r[5]!!,
        r[6]!!,r[7]!!.toLong(),r[8]!!,r[9]=="1",r[10]!!.toLong(),r[11]?.toLong(),r[12]=="1")
    @Synchronized fun get(key: String) = rows("SELECT $TRACKS FROM tracks WHERE key=?",key).firstOrNull()
        ?.let(::decode) ?: error("歌曲已移除")
    private fun upsert(t: Track) {
        require(t.source in setOf("local","cloud") && t.key.isNotBlank())
        val search = norm(listOf(t.title,t.artist,t.album,t.path,t.songId).joinToString(" "))
        exec("INSERT OR IGNORE INTO tracks(key,source,path,songId,title,artist,album,duration,search,added) VALUES(?,?,?,?,?,?,?,?,?,?)",
            t.key,t.source,t.path,t.songId,t.title,t.artist,t.album,t.duration,search,System.currentTimeMillis())
        exec("""UPDATE tracks SET title=?,artist=?,album=?,path=?,search=?,
            duration=CASE WHEN ?>0 THEN ? ELSE duration END WHERE key=?""",
            t.title,t.artist,t.album,t.path,search,t.duration,t.duration,t.key)
        if (t.source=="cloud" && t.songId.isNotEmpty()) merge(track(t.title,t.artist,t.album).key,t.key)
    }
    private fun merge(old: String, new: String) {
        if (old == new) return
        val row = rows("SELECT $TRACKS FROM tracks WHERE key=?",old).firstOrNull()?.let(::decode) ?: return
        exec("""UPDATE tracks SET favorite=MAX(favorite,?),inLibrary=MAX(inLibrary,?),
            lastPlayed=CASE WHEN ? IS NULL THEN lastPlayed ELSE MAX(COALESCE(lastPlayed,0),?) END WHERE key=?""",
            if(row.favorite) 1 else 0,if(row.inLibrary) 1 else 0,row.lastPlayed,row.lastPlayed,new)
        exec("INSERT OR IGNORE INTO playlist_tracks SELECT playlistId,?,position FROM playlist_tracks WHERE trackKey=?",new,old)
        exec("DELETE FROM tracks WHERE key=?",old)
    }
    fun relink(key: String, uri: String): String {
        require(readable(uri)) { "请重新授权音频文件" }
        return write {
            val old = get(key)
            require(old.source=="local")
            val next = old.copy(key="local:$uri",path=uri)
            upsert(next)
            merge(key,next.key)
            next.key
        }
    }
    private fun prune() = exec("""DELETE FROM tracks WHERE inLibrary=0 AND favorite=0
        AND lastPlayed IS NULL AND key NOT IN (SELECT trackKey FROM playlist_tracks)""")
    fun played(t: Track) = write {
        upsert(t)
        val last = scalar("SELECT COALESCE(MAX(lastPlayed),0) FROM tracks")!!.toLong()
        exec("UPDATE tracks SET lastPlayed=? WHERE key=?",maxOf(System.currentTimeMillis(),Math.addExact(last,1)),t.key)
        exec("""UPDATE tracks SET lastPlayed=NULL WHERE source=? AND key IN
            (SELECT key FROM tracks WHERE source=? AND lastPlayed IS NOT NULL ORDER BY lastPlayed DESC,rowid DESC LIMIT -1 OFFSET 500)""",
            t.source,t.source)
        prune()
    }
    private fun sourceFilter(source: String) = when(source) {
        "all" -> "1"
        "cloud" -> "source='cloud'"
        "local" -> "source='local'"
        "netease" -> "source='cloud' AND (songId<>'' OR key LIKE 'cloud-meta:%')"
        "other" -> "source='cloud' AND songId='' AND key NOT LIKE 'cloud-meta:%'"
        else -> error("未知来源")
    }
    fun clearHistory(source: String = "all") = write {
        exec("UPDATE tracks SET lastPlayed=NULL WHERE "+sourceFilter(source))
        prune()
    }
    fun favorite(key: String, enabled: Boolean) = write {
        get(key)
        val bit = if (enabled) 1 else 0
        exec("UPDATE tracks SET favorite=?,inLibrary=MAX(inLibrary,?) WHERE key=?",bit,bit,key)
        prune()
    }
    fun remove(key: String, historyOnly: Boolean = false) = write {
        get(key)
        if (historyOnly) exec("UPDATE tracks SET lastPlayed=NULL WHERE key=?",key)
        else {
            exec("UPDATE tracks SET inLibrary=0,favorite=0 WHERE key=?",key)
            exec("DELETE FROM playlist_tracks WHERE trackKey=?",key)
        }
        prune()
    }
    private fun checkList(id: String) = require(scalar("SELECT id FROM playlists WHERE id=?",id)!=null) { "歌单不存在" }
    private fun name(raw: String, id: String): String {
        val name = raw.trim()
        require(name.sizeCp in 1..80)
        require(scalar("SELECT id FROM playlists WHERE nameKey=? AND id<>?",norm(name),id)==null) { "已有同名歌单" }
        return name
    }
    fun createPlaylist(raw: String) = write {
        val id = UUID.randomUUID().toString().replace("-","")
        val n = name(raw,id)
        exec("INSERT INTO playlists VALUES(?,?,?,?)",id,n,norm(n),System.currentTimeMillis())
        id
    }
    fun rename(id: String, raw: String) = write {
        checkList(id)
        val n = name(raw,id)
        exec("UPDATE playlists SET name=?,nameKey=? WHERE id=?",n,norm(n),id)
    }
    fun deletePlaylist(id: String) = write { checkList(id); exec("DELETE FROM playlists WHERE id=?",id); prune() }
    private fun addMember(id: String, key: String) {
        exec("UPDATE tracks SET inLibrary=1 WHERE key=?",key)
        if (id.isNotEmpty()) exec("""INSERT OR IGNORE INTO playlist_tracks VALUES(?,?,
            (SELECT COALESCE(MAX(position),-1)+1 FROM playlist_tracks WHERE playlistId=?))""",id,key,id)
    }
    fun add(tracks: List<Track>, id: String = "") = write {
        if (id.isNotEmpty()) checkList(id)
        tracks.forEach { upsert(it); addMember(id,it.key) }
    }
    fun membership(id: String, key: String, enabled: Boolean) = write {
        checkList(id); get(key)
        if (enabled) addMember(id,key)
        else exec("DELETE FROM playlist_tracks WHERE playlistId=? AND trackKey=?",id,key)
    }
    fun reorder(id: String, keys: List<String>) = write {
        checkList(id)
        val existing = rows("SELECT trackKey FROM playlist_tracks WHERE playlistId=?",id).map { it.first() }
        require(existing.size==keys.size && existing.toSet()==keys.toSet()) { "歌单已变化，请刷新" }
        keys.forEachIndexed { i,key -> exec("UPDATE playlist_tracks SET position=? WHERE playlistId=? AND trackKey=?",i,id,key) }
    }
    fun query(view: String = "recent", source: String = "all", query: String = "", id: String = "", page: Int = 0): LibraryPage {
        val result = synchronized(this) {
            val args = mutableListOf<String>()
            val where = mutableListOf(when(view) {
                "recent" -> "lastPlayed IS NOT NULL"
                "loved" -> "favorite=1"
                "playlist" -> {
                    checkList(id); args.add(id)
                    "key IN (SELECT trackKey FROM playlist_tracks WHERE playlistId=?)"
                }
                else -> "inLibrary=1"
            })
            if (source!="all") where += sourceFilter(source)
            for (word in norm(query).split(Regex("[\\s\\p{Z}]+")).filter(String::isNotBlank)) {
                where += "search LIKE ? ESCAPE '\\'"
                args += "%"+word.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%"
            }
            val filter = " FROM tracks t WHERE "+where.joinToString(" AND ")
            val total = db.query("SELECT COUNT(*)$filter",args).single()[0]!!.toInt()
            val at = page.coerceIn(0,(total-1)/50)
            val order = when (view) {
                "recent" -> "lastPlayed DESC,rowid DESC"
                "playlist" -> { args += id; "(SELECT position FROM playlist_tracks WHERE trackKey=t.key AND playlistId=?)" }
                else -> "added DESC,title"
            }
            val list = db.query("SELECT $TRACKS$filter ORDER BY $order LIMIT 50 OFFSET "+at*50,args).map(::decode)
            val playlists = rows("SELECT $PLAYLISTS FROM playlists ORDER BY created,id").map { Playlist(it[0]!!,it[1]!!,it[2]!!,it[3]!!.toLong()) }
            fun counts(sql: String) = rows(sql).associate { it[0]!! to it[1]!!.toInt() }
            LibraryPage(list,total,at,playlists,counts("SELECT playlistId,COUNT(*) FROM playlist_tracks GROUP BY playlistId"),
                counts("SELECT source,COUNT(*) FROM tracks WHERE lastPlayed IS NOT NULL GROUP BY source"),emptySet())
        }
        // 内容提供者可能在云端，只在分页之后、锁外探测访问能力。
        return result.copy(unavailable = result.tracks.filter { it.source=="local" && !readable(it.path) }.map { it.key }.toSet())
    }
    @Synchronized override fun close() = db.close()
}
