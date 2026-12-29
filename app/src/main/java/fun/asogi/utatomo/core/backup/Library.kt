package `fun`.asogi.utatomo.core.backup

import `fun`.asogi.utatomo.core.model.OpenSql
import java.io.File
import `fun`.asogi.utatomo.core.model.Sql

// 保留 Windows 的 key/path 与 UTC 数值，不把桌面路径当成 Android 的可读文件。
data class Track(
    val key: String, val source: String, val path: String, val songId: String,
    val title: String, val artist: String, val album: String, val duration: Long,
    val search: String, val favorite: Boolean, val added: Long, val lastPlayed: Long?, val inLibrary: Boolean,
)
data class Playlist(val id: String, val name: String, val nameKey: String, val created: Long)
data class Membership(val playlistId: String, val trackKey: String, val position: Long)
data class Library(val tracks: List<Track> = emptyList(), val playlists: List<Playlist> = emptyList(),
                   val playlistTracks: List<Membership> = emptyList())

internal const val TRACKS = "key,source,path,songId,title,artist,album,duration,search,favorite,added,lastPlayed,inLibrary"
internal const val PLAYLISTS = "id,name,nameKey,created"
internal const val LINKS = "playlistId,trackKey,position"

internal fun readLibrary(file: File, open: OpenSql): Library = open.open(file,true).use(::snapshotLibrary)

internal fun snapshotLibrary(db: Sql): Library {
    require(db.query("PRAGMA integrity_check").single().single() == "ok" &&
        db.query("PRAGMA user_version").single().single() == "2") { "曲库损坏或版本不兼容" }
    val tables = db.query("SELECT name FROM sqlite_master WHERE type='table'").map { it.first() }
    require(tables.containsAll(listOf("tracks","playlists","playlist_tracks"))) { "缺少曲库表" }
    // 明列字段而非 SELECT *，即使空表也要验证列名。
    val tracks = db.query("SELECT $TRACKS FROM tracks").map { r ->
        Track(r[0]!!,r[1]!!,r[2]!!,r[3]!!,r[4]!!,r[5]!!,r[6]!!,r[7]!!.toLong(),r[8]!!,
            r[9] != "0",r[10]!!.toLong(),r[11]?.toLong(),r[12] != "0")
    }
    val lists = db.query("SELECT $PLAYLISTS FROM playlists").map { Playlist(it[0]!!,it[1]!!,it[2]!!,it[3]!!.toLong()) }
    val links = db.query("SELECT $LINKS FROM playlist_tracks").map { Membership(it[0]!!,it[1]!!,it[2]!!.toLong()) }
    return Library(tracks,lists,links)
}

internal fun writeLibrary(file: File, open: OpenSql, library: Library) = open.open(file,false).use { db ->
    db.execute("PRAGMA foreign_keys = ON")
    db.execute("BEGIN")
    try {
        createTables(db)
        insertLibrary(db,library)
        db.execute("PRAGMA user_version=2")
        db.execute("COMMIT")
    } catch (e: Exception) {
        db.execute("ROLLBACK")
        throw e
    }
}

internal fun createTables(db: Sql) {
    db.execute("""CREATE TABLE tracks (
        key TEXT PRIMARY KEY, source TEXT NOT NULL, path TEXT NOT NULL, songId TEXT NOT NULL,
        title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, duration INTEGER NOT NULL DEFAULT 0,
        search TEXT NOT NULL, favorite INTEGER NOT NULL DEFAULT 0, added INTEGER NOT NULL, lastPlayed INTEGER,
        inLibrary INTEGER NOT NULL DEFAULT 0)""")
    db.execute("CREATE TABLE playlists (id TEXT PRIMARY KEY,name TEXT NOT NULL,nameKey TEXT NOT NULL UNIQUE,created INTEGER NOT NULL)")
    db.execute("""CREATE TABLE playlist_tracks (
        playlistId TEXT REFERENCES playlists(id) ON DELETE CASCADE,
        trackKey TEXT REFERENCES tracks(key) ON DELETE CASCADE ON UPDATE CASCADE,
        position INTEGER NOT NULL, PRIMARY KEY(playlistId,trackKey))""")
    db.execute("CREATE INDEX recent_tracks ON tracks(source,lastPlayed DESC)")
}

internal fun insertLibrary(db: Sql, library: Library) {
    for (t in library.tracks) db.execute("INSERT INTO tracks($TRACKS) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
        listOf(t.key,t.source,t.path,t.songId,t.title,t.artist,t.album,t.duration,t.search,
            if (t.favorite) 1 else 0,t.added,t.lastPlayed,if (t.inLibrary) 1 else 0))
    for (p in library.playlists) db.execute("INSERT INTO playlists($PLAYLISTS) VALUES(?,?,?,?)",
        listOf(p.id,p.name,p.nameKey,p.created))
    for (m in library.playlistTracks) db.execute("INSERT INTO playlist_tracks($LINKS) VALUES(?,?,?)",
        listOf(m.playlistId,m.trackKey,m.position))
}
