package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.data.remote.*
import `fun`.asogi.utatomo.core.model.Line
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import `fun`.asogi.utatomo.core.lyrics.Song
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class RemoteTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun normalizesSongAndAllowedCover() {
        val j=JsonParser.parseString("""{"id":12,"name":"光","dt":100,"ar":[{"name":"A"},{"name":"B"}],"al":{"name":"CD","picUrl":"http://p1.music.126.net/1.jpg"}}""")
        val detail=parseSong(j.asJsonObject)
        assertEquals("A / B",detail.song.artist)
        assertEquals("https://p1.music.126.net/1.jpg?param=300y300",coverUrl(detail.cover).toString())
        assertThrows(IllegalArgumentException::class.java) { coverUrl("https://p1.music.126.net.fake.org/test") }
        assertFalse(imageHeader("<html>".toByteArray()))
        assertTrue(imageHeader("RIFF0000WEBP".toByteArray()))
    }
    @Test fun meaningsExcludeAdsExamplesAndDuplicates() {
        val j=JsonParser.parseString("""{"newjc":{"trs":[{"l":["希望","希望","朝阳"],"exam":{"meaning":"例句"}}]},"ec":{"tran":"早晨"}}""")
        assertEquals(listOf("希望","朝阳"),definitions(j.asJsonObject,true))
        assertEquals(listOf("早晨"),definitions(j.asJsonObject,false))
    }
    @Test fun translationBatchesRespectOriginal() {
        val sizes=mutableListOf<Int>()
        val before=List(27) { Line("$it",translation=if (it==3) "原译" else "") }
        val after=runBlocking { translateMissing(before) { group -> sizes+=group.size; group.map { "译$it" } } }
        assertEquals(listOf(12,12,2),sizes)
        assertEquals(before[3],after[3])
        assertTrue(after[23].machineTranslation)
        assertEquals("译23",after[23].translation)
    }
    @Test fun atomicCacheCannotResurrectClearedData() {
        val cache=DiskCache(temp.root)
        val old=cache.epoch
        val file=cache.file("netease","42")
        cache.put(file,"{}".toByteArray(),old)
        assertEquals(2L,cache.size())
        assertEquals(1,cache.export().size)
        cache.clear()
        cache.put(file,byteArrayOf(1),old)
        assertEquals(0L,cache.size())
    }

    // 拦截实际构建的 OkHttp 请求，逐步给出错位、限流和成功响应，不依赖公共服务状态。
    private fun services(answer: (HttpUrl)->String): RemoteServices {
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(answer(request.url).toResponseBody()).build()
        }.build()
        return RemoteServices(DiskCache(temp.root),http)
    }
    @Test fun misalignedTranslationRetriesAndFallsBack() {
        val calls=mutableListOf<String>()
        val api=services { url ->
            val q=url.queryParameter("q")
            calls+=url.host+":"+q
            when {
                url.host=="api.mymemory.translated.net" -> """{"responseStatus":200,"responseData":{"translatedText":"早晨"}}"""
                q=="morning" -> "[]"
                q=="sun" -> """[[["太阳"]]]"""
                else -> """[[["合并错行"]]]"""
            }
        }
        val lines=listOf(Line("morning"),Line("sun"))
        val got=runBlocking { api.supplement(lines) }
        assertEquals(listOf("早晨","太阳"),got.map { it.translation })
        assertEquals(4,calls.size)
        assertEquals(got,runBlocking { api.supplement(lines) })
        assertEquals(4,calls.size)
    }
    @Test fun youdaoLanguageAndUrlEncoding() {
        val languages=mutableListOf<String>()
        val api=services { url ->
            languages+=url.queryParameter("le")!!
            """{"ec":{"meaning":"英语"},"jc":{"l":"日语"}}"""
        }
        for (lang in listOf("ja","en")) {
            val result=runBlocking { api.dictionary("a & b",lang) }
            assertTrue(result.link.endsWith("lang=$lang"))
            assertTrue("%26" in result.link)
        }
        assertEquals(listOf("jap","eng"),languages)
    }
    @Test fun qualityCheckOnlyLoadsTwoOtherRecordings() {
        val ids=mutableListOf<String>()
        val api=services { url ->
            val id=url.queryParameter("id")!!
            ids+=id
            val at=if(id=="1") "00.100" else "01.500"
            """{"code":200,"lrc":{"lyric":"[00:00]明日は晴天\n[00:$at]光の中へ"},"yrc":null}"""
        }
        val selected=Song("1","光","A",duration=10000)
        val choices=(1..6).map { selected.copy(id=it.toString()) }
        val versions=runBlocking { api.versions(selected,choices) }
        assertEquals(listOf("1","2","3"),ids)
        assertEquals("2",versions.first().sourceSongId)
    }
    @Test fun cancellationPropagatesToRunningCall() {
        val started=CompletableDeferred<Unit>()
        val cancelled=CountDownLatch(1)
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            started.complete(Unit)
            val end=System.nanoTime()+3_000_000_000
            while (!chain.call().isCanceled() && System.nanoTime()<end) Thread.sleep(10)
            if (chain.call().isCanceled()) cancelled.countDown()
            throw java.io.IOException()
        }.build()
        runBlocking {
            val task=launch { RemoteServices(DiskCache(temp.root),http).detail("42") }
            withTimeout(3000) { started.await() }
            task.cancelAndJoin()
        }
        assertTrue(cancelled.await(2,TimeUnit.SECONDS))
    }
}
