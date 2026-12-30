package `fun`.asogi.utatomo.core.lyrics

import `fun`.asogi.utatomo.core.model.*
import java.text.Normalizer
import kotlin.math.abs

data class Song(val id: String, val title: String, val artist: String, val album: String = "",
                val duration: Long = 0, val fromQueue: Boolean = false)
data class Issue(val start: Long, val text: String, val interval: Long)
data class Version(
    val id: String, val label: String, val text: String, val translation: String,
    val pronunciation: String, val characters: Int, val quality: Int, val timingIssues: List<Issue>,
    val sourceSongId: String = "", val source: String = "",
    val references: Map<String, List<Reference>> = emptyMap(),
) {
    fun lines(): List<Line> = alignPronunciation(alignTranslation(parseLyrics(text), translation), pronunciation)
        .map { it.copy(readingReferences = references[normalize(it.text)].orEmpty()) }
}

internal val credit = Regex("""^\s*(?:作词|作曲|编曲|作詞|編曲|词|曲|歌|詞|唄|制作人|混音|母带|演唱)\s*[:：]""")
private val symbols = Regex("""[^\p{L}\p{N}]+""")
private fun normalize(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC)
    .replace(symbols, "").lowercase().replace("ß", "ss").replace('ς', 'σ')

private val suffix=Regex("""\s*[(（【\[].+?[)）】\]]\s*$""")
private val artistSeparator=Regex("""[/、,，&;；]""")
internal fun sameTitle(a: String,b: String): Boolean {
    fun base(s: String)=normalize(s.replace(suffix,""))
    val left=normalize(a)
    val right=normalize(b)
    return a.trim()==b.trim() || left.isNotEmpty() && right.isNotEmpty() &&
        (left==right || base(a)==right || left==base(b))
}

internal fun compatibleArtist(a: String,b: String): Boolean {
    val left=normalize(a)
    val right=normalize(b)
    if (left.isEmpty() || right.isEmpty() || left==right) return true
    if (minOf(left.length,right.length)>=3 && (left in right || right in left)) return true
    val names=a.split(artistSeparator).map(::normalize).filter(String::isNotBlank)
    return b.split(artistSeparator).any { normalize(it) in names }
}

// difflib.SequenceMatcher：每一段取最早的最长公共连续块，再分别匹配左右两边。
// 长标题的高频字符只准用于延伸匹配，歌词正文比较则关闭 autojunk。
internal fun similarity(left: String, right: String, autojunk: Boolean = true): Double {
    val a = left.codePoints().toArray()
    val b = right.codePoints().toArray()
    if (a.isEmpty() && b.isEmpty()) return 1.0
    val positions = b.indices.groupBy { b[it] }.filterValues {
        !autojunk || b.size < 200 || it.size <= b.size/100+1
    }
    data class Span(val lo: Int, val hi: Int, val from: Int, val to: Int)
    val work = ArrayDeque<Span>()
    work.add(Span(0, a.size, 0, b.size))
    var matched = 0
    while (work.isNotEmpty()) {
        val (lo, hi, from, to) = work.removeLast()
        var x = lo
        var y = from
        var size = 0
        var previous = emptyMap<Int, Int>()
        for (i in lo until hi) {
            val row = mutableMapOf<Int, Int>()
            for (j in positions[a[i]].orEmpty()) {
                if (j < from) continue
                if (j >= to) break
                val n = (previous[j-1] ?: 0)+1
                row[j] = n
                if (n > size) { x = i-n+1; y = j-n+1; size = n }
            }
            previous = row
        }
        while (x > lo && y > from && a[x-1] == b[y-1]) { x--; y--; size++ }
        while (x+size < hi && y+size < to && a[x+size] == b[y+size]) size++
        if (size == 0) continue
        matched += size
        if (lo < x && from < y) work.add(Span(lo,x,from,y))
        if (x+size < hi && y+size < to) work.add(Span(x+size,hi,y+size,to))
    }
    return 2.0*matched/(a.size+b.size)
}

fun rankSongs(songs: List<Song>, title: String, artist: String, album: String = "", duration: Long = 0): List<Song> {
    fun score(song: Song): Double {
        var result = 60*similarity(normalize(title), normalize(song.title)) +
            25*similarity(normalize(artist), normalize(song.artist))
        if (album.isNotEmpty() && normalize(song.album) == normalize(album)) result += 10
        if (duration != 0L && song.duration != 0L) result += maxOf(-20.0, 15-abs(duration-song.duration)/1000.0)
        if (song.fromQueue) result += 30
        return result
    }
    // 桌面版用逆序字典覆盖：保留首次出现的实体，同分顺序由最后一次出现的位置决定。
    return songs.asReversed().associateBy { it.id }.values.map { it to score(it) }
        .sortedByDescending { it.second }.map { it.first }
}

// 只筛掉外部播放器没有歌曲 ID 时的明显错配；不改变人工搜索、ID 命中或候选排名。
internal fun plausibleMatch(title: String,duration: Long,candidate: Song): Boolean {
    val shorter=minOf(duration,candidate.duration)
    if(shorter>0 && abs(duration-candidate.duration)>maxOf(45_000L,shorter*2/5)) return false
    val a=normalize(title)
    val b=normalize(candidate.title)
    if(a.isEmpty() || b.isEmpty()) return title.trim()==candidate.title.trim()
    return a in b || b in a || similarity(a,b)>=.35
}

internal fun trustedMatch(title: String,artist: String,duration: Long,candidate: Song): Boolean {
    if (!plausibleMatch(title,duration,candidate) || !compatibleArtist(artist,candidate.artist)) return false
    if (sameTitle(title,candidate.title)) return true
    if (artist.isBlank() || candidate.artist.isBlank()) return false
    val a=normalize(title)
    val b=normalize(candidate.title)
    return minOf(a.length,b.length)>=2 && (a in b || b in a || similarity(a,b)>=.8)
}

fun sameRecording(a: Song, b: Song?) = b != null && a.duration != 0L && b.duration != 0L &&
    normalize(a.title) == normalize(b.title) && normalize(a.artist) == normalize(b.artist) &&
    abs(a.duration-b.duration) <= 2500

fun timingIssues(lines: List<Line>): List<Issue> = lines.zipWithNext().mapNotNull { (a,b) ->
    val text = a.text.trim()
    if (a.start == null || b.start == null || a.words.isNotEmpty() || credit.containsMatchIn(text) ||
        normalize(text).sizeCp < 4) return@mapNotNull null
    val gap = b.start-a.start
    if (gap < (if (b.text.isBlank()) 800 else 300)) Issue(a.start, text, gap) else null
}

fun sortVersions(versions: List<Version>): List<Version> {
    val minimum = (versions.maxOfOrNull { it.characters } ?: 0)*0.8
    return versions.sortedWith(compareByDescending<Version> { it.characters >= minimum }
        .thenBy { it.timingIssues.size }.thenByDescending { it.quality })
}

// 输入是服务响应各字段的 lyric 值；读音、译文不作为独立原文参与排名。
fun lyricVersions(payload: Map<String, String?>): List<Version> = sortVersions(listOf("yrc","lrc").mapNotNull { key ->
    val text = payload[key].orEmpty()
    val lines = parseLyrics(text)
    val meaningful = lines.filter { it.text.isNotBlank() && !credit.containsMatchIn(it.text) }
    if (meaningful.isEmpty()) return@mapNotNull null
    val y = key == "yrc"
    val timed=meaningful.any { it.words.isNotEmpty() }
    Version(key, if (timed) "逐字歌词" else if(meaningful.any { it.start!=null }) "逐行歌词" else "纯文本",
        text, payload[if (y) "ytlrc" else "tlyric"].orEmpty().ifBlank { payload["tlyric"].orEmpty() },
        payload[if (y) "yromalrc" else "romalrc"].orEmpty().ifBlank { payload["romalrc"].orEmpty() },
        meaningful.sumOf { it.text.sizeCp },
        when {
            timed -> 2
            meaningful.any { it.start != null } -> 1
            else -> 0
        }, timingIssues(lines))
})

// 在线候选之间先排质量；不要让外部来源的署名、链接或标点抬高整组 80% 门槛。
internal fun upgradeEmbedded(embedded: Version,online: List<Version>): List<Version> {
    if (online.isEmpty()) return listOf(embedded)
    fun content(v: Version)=parseLyrics(v.text).filterNot { credit.containsMatchIn(it.text) }
        .sumOf { normalize(it.text).sizeCp }
    val base=content(embedded)
    val ranked=sortVersions(online)
    val best=ranked.firstOrNull { v ->
        if (v.quality<embedded.quality || v.id=="yrc" && v.quality!=2) return@firstOrNull false
        val size=content(v)
        if (size==0 || size<base*.8) return@firstOrNull false
        v.quality>embedded.quality || size>base ||
            v.translation.isNotBlank() && embedded.translation.isBlank() ||
            v.pronunciation.isNotBlank() && embedded.pronunciation.isBlank() ||
            size==base && v.timingIssues.size<=embedded.timingIssues.size &&
                (embedded.translation.isBlank() || v.translation.isNotBlank()) &&
                (embedded.pronunciation.isBlank() || v.pronunciation.isNotBlank())
    }
    return if (best==null) listOf(embedded)+ranked else listOf(best)+(ranked-best)+embedded
}

fun lyricOptions(selected: Song, candidates: List<Song>, load: (String) -> Map<String, String?>): List<Version> {
    val versions = lyricVersions(load(selected.id)).map {
        it.copy(sourceSongId = selected.id, source = "网易云 · " + selected.id + " · " + it.label)
    }.toMutableList()
    if (versions.firstOrNull()?.timingIssues.isNullOrEmpty()) return versions
    fun content(v: Version) = normalize(parseLyrics(v.text).filterNot { credit.containsMatchIn(it.text) }
        .joinToString("") { it.text })
    val baseline = content(versions.first())
    for (song in candidates.filter { it.id != selected.id && sameRecording(it, selected) }.take(2)) {
        val others = try { lyricVersions(load(song.id)) }
            catch (_: java.io.IOException) { continue }
            catch (_: IllegalArgumentException) { continue }
        for (v in others) if (similarity(baseline, content(v), false) >= .85) {
            versions += v.copy(id = song.id + ":" + v.id, sourceSongId = song.id,
                label = v.label + " · 同版本候选 " + song.id,
                source = "网易云 · " + song.id + " · " + song.album + " · 同版本替代歌词")
        }
    }
    val references = versions.flatMap { v -> v.lines().filter { it.pronunciation.isNotEmpty() }
        .map { it.text to Reference(it.pronunciation, v.sourceSongId) } }
    return sortVersions(versions.map { v -> v.copy(references = references.filter { it.second.source != v.sourceSongId }
        .groupBy({ normalize(it.first) }, { it.second })) })
}
