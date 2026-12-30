package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.lyrics.*
import `fun`.asogi.utatomo.media.coordinator.*
import `fun`.asogi.utatomo.media.external.*
import org.junit.Assert.*
import org.junit.Test

class EmbeddedLyricsTest {
    private val title="月夜見海月"
    private val artist="スリーズブーケ"
    private val credit="""{"t":0,"c":[{"tx":"作词: "},{"tx":"ケリー","li":"http:\/\/example.org\/cover","or":"orpheus:\/\/artist\/1"}]}"""
    private val colorOs="""{"lyric":"{\"t\":0,\"c\":[{\"tx\":\"作词: \"},{\"tx\":\"ケリー\",\"li\":\"http:\\\/\\\/example.org\",\"or\":\"orpheus:\\\/\\\/artist\"}]}\n[00:12.34]朝の光\n[00:18.90]星の海","songName":"月夜見海月","artist":"スリーズブーケ"}"""
    private val lrc="[00:12.34]朝の光\n[00:18.90]星の海"
    private fun extract(text: String)=extractEmbeddedLyric(text,title,artist)
    private fun version(text: String)=requireNotNull(embeddedVersion(requireNotNull(extract(text))))

    @Test fun colorOsObjectAndRawLrcYieldSameTimedText() {
        val fromWrapper=version(colorOs)
        assertEquals(version("$credit\n$lrc"),fromWrapper)
        val lines=fromWrapper.lines()
        assertEquals(listOf(0L,12340L,18900L),lines.map { it.start })
        assertEquals(listOf("作词: ケリー","朝の光","星の海"),lines.map { it.text })
        assertEquals(6,fromWrapper.characters)
        assertFalse(listOf("{","http","orpheus","\\n","\\\"").any { it in fromWrapper.text })
    }

    @Test fun escapedLongTextDecodesOnceAndNeverFeedsSlashNToEnglishDictionary() {
        val rows=List(150) { "テスト 第$it 行" }
        val body=rows.joinToString("\\n")
        assertNull(extract(body))
        assertNull(extract("""{"lyric":"朝\\n昼\\n夜"}"""))
        val clean=version("""{"lyric":"$body","songName":"月夜見海月 (别名)"}""").lines()
        assertEquals(rows,clean.map { it.text })
        assertTrue(clean.all { it.start==null && 'n' !in it.text })
    }

    @Test fun nullFieldsEmptyShellsArraysTruncatedObjectsAndSingleStatusLinesFailClosed() {
        for (bad in listOf("", "一行", "第一句\n ", "[00:01]状态栏", "[00:99]甲[00:88]乙",
            "[歌][词]", "[ar:歌手]\n[ti:歌名]\n仅一句", "[10,2][20,1]", "content://media/123",
            "[[1,2],[3,4]]","[1,1](1,1,0)[2,2](2,2,0)","歌名\n[00:01]当前句",
            "/sdcard/netease/lyric/123",credit,"$credit\n$credit","$credit\n{\"t\":2,\"c\":[",
            """{"songName":"月夜見海月","artist":"スリーズブーケ"}""",
            """{"c":[{},{}],"extra":[1,2]}""","""{"lyric":null,"lrc":[1,2]}""",
            """{"lyric":"[00:01]甲\n[00:02]乙"}垃圾""","""{lyric:"[00:01]甲\n[00:02]乙"}""",
            colorOs.dropLast(1),colorOs.take(120),colorOs.replace(title,"另一首歌"),
            colorOs.replace(artist,"其他歌手"),colorOs+" ".repeat(65536),
            "坏前缀\\n$lrc","$lrc\n\"lyric\":\"残片","$lrc\n{\"lyric\":\"残片","$lrc\norpheus://artist")) {
            assertNull(bad.take(40),extract(bad))
        }
    }

    @Test fun nestedFieldsCompactTimeTagsAndPlainText() {
        for (key in listOf("lrc","tlyric","lyric","yrc")) {
            val nested="""{"$key":{"lyric":"[00:01.01]甲[00:02]乙"}}"""
            assertEquals(listOf("甲","乙"),version(nested).lines().map { it.text })
        }
        assertEquals(listOf("甲","乙"),version("""{"yrc":null,"lyric":"一句","lrc":"甲\r\n乙"}""").lines().map { it.text })
        assertEquals(listOf(100L,210L),version("[100,100](100,100,0)甲[210,50](210,50,0)乙").lines().map { it.start })
        assertEquals(listOf("唱","唱"),version("[00:01][00:02]唱").lines().map { it.text })
    }

    @Test fun creditsDoNotTurnPlainSongsIntoOneLineOrHideTheFirstWord() {
        val plain=parseLyrics("$credit\n甲\n乙")
        assertEquals(listOf("作词: ケリー","甲","乙"),plain.map { it.text })
        assertTrue(plain.all { it.start==null })
        val timed=parseLyrics("[offset:+0]\n$credit\n[0,500](0,500,0)朝\n[600,500](600,500,0)日")
        assertEquals(listOf("朝","日"),timed.map { it.text })
        assertEquals("朝",timed.first().words.single().text)
        assertEquals(600L,parseLyrics("[offset:100]\n"+credit.replace(":0",":500")+"\n$lrc").first().start)
        val garbage=listOf("{\"c\":[","\"tx\":\"残片\",","}]}",colorOs,"http://url","orpheus://bad","甲\\n乙")
        for (prefix in listOf("","[00:00]","[0,300](0,300,0)")) {
            for (bad in garbage) assertTrue("未过滤 $bad",parseLyrics(prefix+bad).isEmpty())
        }
    }

    @Test fun twoKeysLateArrivalAndTitleContamination() {
        val first=Metadata("当前句",title,artist,mediaId="42",lyric="/storage/lyrics/42")
        val shell=resolveMeta(NETEASE,first,null,null,"""{"songName":"月夜見海月"}""")
        assertEquals("",shell.lyric)
        val full=resolveMeta(NETEASE,first,null,shell,colorOs)
        assertEquals(extract(colorOs),full.lyric)
        val next=first.copy(title="第二句",displayTitle="第三句",lyric="一行")
        assertEquals(title,resolveMeta(NETEASE,next,null,full).title)
        assertEquals(full.lyric,resolveMeta(NETEASE,next,null,full).lyric)
        assertEquals("",resolveMeta(NETEASE,next.copy(mediaId="43"),null,full,colorOs).lyric)
        val polluted=Metadata(title,"[00:01]歌词",artist,lyric=lrc)
        assertEquals(title,resolveMeta(NETEASE,polluted,null,null).title)
        assertEquals(title,resolveMeta(NETEASE,polluted.copy(displayTitle="正在唱的句子"),Metadata(title),null).title)
        val confirmed=resolveMeta(NETEASE,polluted.copy(displayTitle="正在唱的句子",lyric=""),null,null,colorOs)
        assertEquals(title,confirmed.title)
        assertEquals(extract(colorOs),confirmed.lyric)
        val noId=resolveMeta(NETEASE,polluted,null,null)
        assertEquals("",resolveMeta(NETEASE,Metadata(title,artist="另一人"),null,noId).lyric)
        assertEquals("Spotify",playerName("com.spotify.music") { null })
        for (pkg in listOf("com.spotify.music","com.tencent.qqmusic","com.apple.android.music","com.kugou.android")) {
            val m=resolveMeta(pkg,polluted.copy(mediaId="track:local:42"),null,null,colorOs)
            assertEquals(title,m.title)
            assertEquals("track:local:42",m.mediaId)
            assertTrue(m.lyric.isBlank())
        }
    }

    @Test fun artistOverlapAndShortSimilarTitlesAreNotEnoughOnTheirOwn() {
        val song=Song("1","晨光","光海 / 晴",duration=120000)
        assertTrue(trustedMatch("晨光（朝の光）","晴",120600,song))
        assertFalse(trustedMatch("晨曲","晴",120600,song))
        assertFalse(trustedMatch("晨光","光",120600,song))
        assertFalse(trustedMatch("晨光","晴",980000,song))
    }

    @Test fun onlineLineWordCompletenessAndOfflineFallback() {
        val embedded=version(colorOs)
        val plain=version("朝の光\n星の海")
        val yrc="[12340,2000](12340,2000,0)朝の光\n[18900,2000](18900,2000,0)星の海"
        val translated=mapOf("lrc" to lrc,"tlyric" to "[00:12.34]晨光","romalrc" to "[00:18.90]hoshi no umi")
        val online=lyricVersions(translated)
        val upgraded=upgradeEmbedded(embedded,online)
        assertEquals(listOf("lrc","embedded"),upgraded.map { it.id })
        assertEquals("晨光",upgraded.first().lines()[0].translation)
        assertEquals("hoshi no umi",upgraded.first().lines()[1].pronunciation)
        assertEquals("lrc",upgradeEmbedded(embedded.copy(characters=9999),online).first().id)
        assertEquals("lrc",upgradeEmbedded(plain,lyricVersions(mapOf("lrc" to lrc))).first().id)
        assertEquals("yrc",upgradeEmbedded(embedded,lyricVersions(translated+("yrc" to yrc))).first().id)
        assertEquals("lrc",upgradeEmbedded(embedded,lyricVersions(mapOf("lrc" to "$lrc\n[00:21]明日"))).first().id)
        assertEquals(embedded,upgradeEmbedded(embedded,lyricVersions(translated+("lrc" to "[00:00]朝"))).first())
        assertEquals(listOf(embedded),upgradeEmbedded(embedded,emptyList()))
    }
}
