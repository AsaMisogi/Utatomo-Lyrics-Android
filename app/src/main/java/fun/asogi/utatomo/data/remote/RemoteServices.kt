package `fun`.asogi.utatomo.data.remote

import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.core.model.Line
import android.text.Html
import com.google.gson.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.*
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val MAX = 4*1024*1024
private const val MUSIC = "https://music.163.com/api/"
const val SLEEVE = "file:///android_asset/sleeve.svg"
data class Detail(val song: Song, val cover: String)
data class Definition(val word: String, val meanings: List<String>, val link: String)
private fun JsonObject.str(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

internal fun parseSong(j: JsonObject): Detail {
    val album = (j["album"] ?: j["al"])?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
    val artists = (j["artists"] ?: j["ar"])?.takeIf { it.isJsonArray }?.asJsonArray
    val id = j.str("id")
    require(id.matches(Regex("[1-9][0-9]{0,19}")) && j.str("name").isNotBlank())
    return Detail(Song(id,j.str("name").trim(),(artists ?: JsonArray()).map { it.asJsonObject.str("name").trim() }
        .filter(String::isNotEmpty).joinToString(" / "),album.str("name"),
        (j.str("duration").ifEmpty { j.str("dt") }.toLongOrNull() ?: 0L).coerceAtLeast(0)),album.str("picUrl"))
}

internal fun coverUrl(input: String): HttpUrl {
    val u = input.toHttpUrl()
    require(u.host.endsWith(".music.126.net") && u.username.isEmpty() && u.password.isEmpty() && u.port in setOf(80,443))
    return u.newBuilder().scheme("https").port(443).setQueryParameter("param","300y300").build()
}
internal fun imageHeader(raw: ByteArray): Boolean {
    fun match(at: Int, magic: String) = raw.size>=at+magic.length && String(raw,at,magic.length,Charsets.ISO_8859_1)==magic
    return match(0,"\u00ff\u00d8\u00ff") || match(0,"\u0089PNG\r\n\u001a\n") || (match(0,"RIFF") && match(8,"WEBP"))
}
internal fun definitions(data: JsonObject, ja: Boolean): List<String> {
    val found = linkedSetOf<String>()
    val skip = setOf("exam","ja_exam_sents","phrases","sentence","lj","ljStyle","ljT","ljPjm")
    val keys = setOf("l","trans","translation","mean","meaning","tran","jmsy")
    fun visit(node: JsonElement?, capture: Boolean, depth: Int) {
        if (node==null || depth>32 || found.size>=8) return
        when {
            node.isJsonArray -> node.asJsonArray.forEach { visit(it,capture,depth+1) }
            node.isJsonObject -> node.asJsonObject.entrySet().forEach { (key,v) ->
                if (key !in skip) visit(v,capture || key in keys,depth+1)
            }
            capture && node.isJsonPrimitive -> {
                val s=node.asString.replace(Regex("<[^>]+>"),"").trim()
                if (s.any { it in '㐀'..'鿿' }) found.add(s)
            }
        }
    }
    if (ja) { visit(data["jc"],false,0); if (found.isEmpty()) visit(data["newjc"],false,0) }
    else visit(data["ec"],false,0)
    return found.toList()
}

private suspend fun <T> attempt(block: suspend ()->T): T? = try { block() }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }

class RemoteServices(private val cache: DiskCache, private val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS).callTimeout(35,TimeUnit.SECONDS)
    .dispatcher(Dispatcher().apply { maxRequests=6; maxRequestsPerHost=3 })
    .followRedirects(false).followSslRedirects(false).build()) {

    // 回调内读完并关闭 body。取消协程同时取消排队、建连和已经开始的流读取。
    private suspend fun get(url: HttpUrl, limit: Int): ByteArray = suspendCancellableCoroutine { cont ->
        val request = Request.Builder().url(url).header("User-Agent","Mozilla/5.0 Utatomo/1.0")
        if (url.host=="music.163.com") request.header("Referer","https://music.163.com/")
        val call = http.newCall(request.build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                cont.resumeWith(runCatching {
                    response.use {
                        val body = it.body ?: throw IOException()
                        if (!it.isSuccessful || body.contentLength()>limit) throw IOException()
                        val input=body.byteStream()
                        val bytes=ByteArrayOutputStream()
                        val buf=ByteArray(16384)
                        while (true) {
                            val n=input.read(buf)
                            if (n<0) break
                            if (bytes.size()+n>limit) throw IOException()
                            bytes.write(buf,0,n)
                        }
                        bytes.toByteArray()
                    }
                })
            }
        })
    }
    private suspend fun request(url: String, vararg params: Pair<String,String>): JsonElement {
        val u=url.toHttpUrl().newBuilder()
        params.forEach { (k,v) -> u.addQueryParameter(k,v) }
        val j=JsonParser.parseString(get(u.build(),MAX).decodeToString(throwOnInvalidSequence=true))
        if (url.startsWith(MUSIC) && j.asJsonObject.str("code")!="200") throw IOException()
        return j
    }
    private suspend fun <T> cached(ns: String,key: String,decode: (JsonElement)->T,
                                   load: suspend ()->JsonElement): T = withContext(Dispatchers.IO) {
        val epoch=cache.epoch
        val f=cache.file(ns,key)
        val hit=attempt { cache.read(f,MAX)?.let { decode(JsonParser.parseString(it.decodeToString())) } }
        if (hit!=null) return@withContext hit
        val data=load()
        val value=decode(data)
        attempt { cache.put(f,data.toString().toByteArray(),epoch) }
        value
    }
    suspend fun search(title: String, artist: String="", album: String="", duration: Long=0): List<Song> {
        val query="$title $artist".trim()
        require(query.length in 1..1024)
        val j=request(MUSIC+"search/get","s" to query,"type" to "1","limit" to "12")
        val songs=(j.asJsonObject.getAsJsonObject("result")?.getAsJsonArray("songs") ?: JsonArray())
            .mapNotNull { runCatching { parseSong(it.asJsonObject).song }.getOrNull() }
        return rankSongs(songs,title,artist,album,duration)
    }
    suspend fun detail(id: String): Detail {
        require(id.matches(Regex("[1-9][0-9]{0,19}")))
        return cached("detail",id,{ parseSong(it.asJsonObject).also { d -> require(d.song.id==id) } }) {
            request(MUSIC+"song/detail/","ids" to "[$id]").asJsonObject.getAsJsonArray("songs")
                .first { it.asJsonObject.str("id")==id }
        }
    }
    suspend fun cover(url: String): String = withContext(Dispatchers.IO) {
        attempt {
            val u=coverUrl(url)
            val epoch=cache.epoch
            val f=cache.file("cover",u.toString())
            val max=2*1024*1024
            if (cache.read(f,max)?.let(::imageHeader)!=true) {
                val raw=get(u,max)
                require(imageHeader(raw))
                cache.put(f,raw,epoch)
            }
            if (f.isFile) f.toURI().toString() else SLEEVE
        } ?: SLEEVE
    }
    private suspend fun lyrics(id: String): Map<String,String> {
        require(id.matches(Regex("[1-9][0-9]{0,19}")))
        return cached("netease",id,{ j ->
            // 新响应和旧缓存走同一入口；译文/音轨的署名不能错配给第一句。
            listOf("yrc","lrc","ytlrc","tlyric","yromalrc","romalrc").associateWith { key ->
                val field=j.asJsonObject[key]
                val value=if (field!=null && field.isJsonObject) field.asJsonObject["lyric"] else field
                val text=value?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
                cleanLyricRows(text,keepCredits=key=="yrc" || key=="lrc").orEmpty().joinToString("\n")
            }.also { require(it.getValue("yrc").isNotBlank() || it.getValue("lrc").isNotBlank()) }
        }) {
            request(MUSIC+"song/lyric","id" to id,"lv" to "-1","tv" to "-1","yv" to "-1","rv" to "-1","kv" to "-1")
        }
    }
    suspend fun versions(selected: Song, candidates: List<Song> = emptyList()) = withContext(Dispatchers.Default) {
        val first=lyrics(selected.id)
        val loaded=mutableMapOf(selected.id to first)
        var options=candidates
        if (!lyricVersions(first).firstOrNull()?.timingIssues.isNullOrEmpty()) {
            if (options.isEmpty()) options=attempt { search(selected.title,selected.artist,selected.album,selected.duration) }.orEmpty()
            options=options.filter { it.id!=selected.id && sameRecording(selected,it) }.distinctBy { it.id }.take(2)
            for (s in options) attempt { loaded[s.id]=lyrics(s.id) }
        }
        lyricOptions(selected,options) { loaded[it] ?: throw IOException() }
    }
    suspend fun dictionary(word: String, language: String): Definition {
        require(language in setOf("ja","en") && word.length in 1..256)
        val ja=language=="ja"
        val terms=cached("dictionary-v2","$language:$word",{ j ->
            definitions(j.asJsonObject,ja).also { require(it.isNotEmpty()) }
        }) { request("https://dict.youdao.com/jsonapi","q" to word,"le" to if (ja) "jap" else "eng") }
        val link="https://www.youdao.com/result".toHttpUrl().newBuilder()
            .addQueryParameter("word",word).addQueryParameter("lang",language).build()
        return Definition(word,terms,link.toString())
    }
    private suspend fun google(text: String): String {
        val data=request("https://translate.googleapis.com/translate_a/single","client" to "gtx","sl" to "auto",
            "tl" to "zh-CN","dt" to "t","q" to text)
        return data.asJsonArray[0].asJsonArray.joinToString("") { it.asJsonArray[0].asString }.trim().also { require(it.isNotBlank()) }
    }
    private suspend fun single(text: String) = attempt { google(text) } ?: run {
        require(text.toByteArray().size<=500)
        val lang=if (text.any { it in 'ぁ'..'ヿ' || it in '㐀'..'鿿' }) "ja" else "en"
        val j=request("https://api.mymemory.translated.net/get","q" to text,"langpair" to "$lang|zh-CN").asJsonObject
        require(j.str("responseStatus")=="200")
        val raw=j.getAsJsonObject("responseData").str("translatedText").also { require(it.isNotBlank()) }
        if ('&' in raw || '<' in raw) Html.fromHtml(raw,0).toString() else raw
    }
    suspend fun supplement(lines: List<Line>): List<Line> = translateMissing(lines) { group ->
        val text=group.joinToString("\n")
        cached("translation",text,{ value ->
            value.asString.lines().also { require(it.size==group.size && it.none(String::isBlank)) }
        }) {
            val batch=if (group.size>1) attempt { google(text).lines() } else null
            val result=if (batch!=null && batch.size==group.size && batch.none(String::isBlank)) batch
                else group.map { single(it).replace('\n',' ') }
            JsonPrimitive(result.joinToString("\n"))
        }
    }
}

internal suspend fun translateMissing(lines: List<Line>, translate: suspend (List<String>)->List<String>): List<Line> {
    val out=lines.toMutableList()
    val missing=lines.indices.filter { lines[it].translation.isBlank() && lines[it].text.isNotBlank() }
    for (group in missing.chunked(12)) {
        val values=translate(group.map { lines[it].text })
        require(values.size==group.size)
        group.forEachIndexed { n,i -> out[i]=lines[i].copy(translation=values[n],machineTranslation=true) }
    }
    return out
}
