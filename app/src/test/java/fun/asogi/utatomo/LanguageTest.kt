package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.model.*
import `fun`.asogi.utatomo.core.language.*
import `fun`.asogi.utatomo.core.kanji.*
import `fun`.asogi.utatomo.core.lyrics.*
import org.junit.Assert.*
import org.junit.Test

class LanguageTest {
    private val a = engine()

    @Test fun contextAndOriginalSurface() {
        assertEquals("ひかり",a.annotate("朝の光を追いかけて").first { it.text == "光" }.reading)
        for (s in listOf("I'll keep the light in your heart.","君と sing again!","我 sing Hello，𠮷！"))
            assertEquals(s,a.annotate(s).joinToString("") { it.text })
        assertEquals("ˈlaɪt",a.annotate("light").single().reading)
    }
    @Test fun cmuVariantsAndStress() {
        assertEquals(126052,cmu.size)
        assertEquals(listOf("R EH1 D","R IY1 D"),cmu.variants("Read").map { it.joinToString(" ") })
        assertTrue(cmu.variants("I’ll").isNotEmpty())
        assertTrue(cmu.variants("zzzxq").isEmpty())
        assertEquals("əɚ",toIpa(listOf("AH0","ER0")))
        assertEquals("əˈstɹeɪ",toIpa("AH0 S T R EY1".split(" ")))
        assertEquals("ɪnˌtɹoʊ",toIpa("IH0 N T R OW2".split(" ")))
        val phones = "AA AE AH AO AW AY B CH D DH EH ER EY F G HH IH IY JH K L M N NG OW OY P R S SH T TH UH UW V W Y Z ZH"
        assertEquals("ɑæʌɔaʊaɪbtʃdðɛɝeɪfɡhɪidʒklmnŋoʊɔɪpɹsʃtθʊuvwjzʒ",toIpa(phones.split(" ")))
    }
    @Test fun hepburn() {
        for ((s,r) in mapOf("きっと" to "kitto","まっちゃ" to "matcha","キャット" to "kyatto","がっこう" to "gakkou",
            "コーヒー" to "koohii","えっ" to "e","あっあっ" to "aa","ハッピー" to "happii","いっしょ" to "issho",
            "つっつ" to "tsuttsu","しんあい" to "shin'ai","きょう" to "kyou","じぇ" to "jie","シェ" to "shie","でぃ" to "di","んー" to "nn")) assertEquals(s,r,romanize(s))
    }
    @Test fun sokuonCarriesOnlyIntoNextToken() {
        for ((text,ref,expected) in listOf(Triple("知っていても","shi tte i te mo","shi tte i te mo"),
            Triple("待っちゃった","ma tcha tta","ma tcha tta"))) {
            val l = a.line(text,ref)
            assertEquals("song",l.readingSource)
            assertEquals(expected,l.tokens.joinToString(" ") { it.romaji })
            assertEquals(readingKana(ref),readingKana(expected.replace(" ","")))
        }
        for ((text,expected) in mapOf("えっ！知って" to "eshitte","知っ て" to "shite","えっ sing て" to "ete",
            "あっ、か" to "aka","つづける" to "tsuzukeru","ｶｯﾄ" to "katto","待っっっ！" to "ma"))
            assertEquals(text,expected,a.line(text).tokens.joinToString("") { it.romaji })
    }
    @Test fun manualCorrectionAffectsCarry() {
        val tokens = a.line("知って").tokens
        a.correct(tokens.first(),"しつ")
        assertEquals(listOf("shitsu","te"),a.line("知って").tokens.map { it.romaji })
        a.correct(tokens.first(),"")
        assertEquals(listOf("shi","tte"),a.line("知って").tokens.map { it.romaji })
        assertEquals("te",applyRomaji(listOf(tokens.first(),tokens.last().copy(manualRomaji="te"))).last().romaji)
    }
    @Test fun particlesAndKanaOnly() {
        val t = a.line("君は明日へ光を追いかけて").tokens.filter { it.pos == "助詞" }.associateBy { it.text }
        for ((p,r) in mapOf("は" to "wa","へ" to "e","を" to "o")) {
            assertEquals(r,t.getValue(p).romaji)
            assertEquals("",t.getValue(p).reading)
        }
        val coffee = a.line("コーヒー sing!").tokens
        assertEquals("koohii",coffee.first().romaji)
        assertEquals("",coffee.first().reading)
        assertTrue(coffee.drop(1).all { it.romaji.isEmpty() })
    }
    @Test fun reverseBoundariesAndUnknowns() {
        assertEquals("しんあいんやきっとしょうねん",readingKana("shi n a i n'ya kitto shōnen"))
        assertEquals("ひかり",readingKana("ヒカリ"))
        assertEquals("まっちゃ",readingKana("matcha"))
        assertEquals("",readingKana("love you"))
        for (bad in listOf("","this is English","a shi ta wa a me","�hi ka ri"))
            assertEquals("dictionary",a.line("君の光を追いかけて",bad).readingSource)
        assertNull(alignReading(listOf(Token("光","ひ"),Token("光","ひ")),"ひひひ"))
        assertNull(alignReading(listOf(Token("食べる","たべる")),"たべた"))
        assertNull(alignReading(listOf(Token("sing",language="en")),"しん"))
        assertNull(alignReading(listOf(Token("空")),"あ".repeat(301)))
    }
    @Test fun songConflictAndReferencesAreIsolated() {
        val base = a.annotate("宇宙を抱いて")
        val l = a.line("宇宙を抱いて","so ra wo i da i te")
        val first = l.tokens.first()
        assertEquals("そら",first.reading)
        assertEquals("sora",first.romaji)
        assertTrue(first.readingConflict)
        assertEquals(setOf("そら","うちゅう"),first.readingCandidates.map { it.reading }.toSet())
        assertEquals(base,a.annotate(l.text))
        assertEquals("うちゅう",a.line(l.text,"u chu u wo i da i te").tokens.first().reading)
        val ref = l.copy(readingReferences=listOf(Reference("u chu u wo i da i te","alt")))
        assertTrue(a.enrich(listOf(ref)).single().tokens.first().readingCandidates.any { it.source.endsWith("alt") })
    }
    @Test fun inlineAndCrossWord() {
        val t = a.enrich(parseLyrics("未来世界（あした）\n君と歩く")).first()
        assertNull(t.cantoneseTokens)
        assertEquals("ashita",t.tokens.single().romaji)
        val escaped = a.enrich(parseLyrics("[00:01]逃(に)げ出(だ)したい")).single().tokens.first()
        assertEquals("にげだし",escaped.reading)
        assertEquals("原文括号注音",escaped.source)
    }
    @Test fun allFivePriorities() {
        val scope = "netease:2154799261"
        val line = parseLyrics("[00:01]額（あたま）に感じる澄んだ空気").single()
            .copy(pronunciation="ga ku ni ka n ji ru su n da ku u ki")
        fun token(id: String = scope) = a.enrich(listOf(line),id).single().tokens.first()
        assertEquals("あたま",token("netease:999").reading)
        assertEquals("ひたい",token().reading)
        assertTrue(token().source.contains("勘误"))
        assertFalse(token().readingConflict)
        a.correct(Token("額"),"かお")
        assertEquals("かお",token().reading)
        a.correct(token(),"custom")
        assertEquals("custom",token().reading)
        a.correct(token(),"")
        assertEquals("かお",token().reading)
        a.correct(Token("額"),"")
        assertEquals("ひたい",token().reading)
    }
    @Test fun scopedCorrectionReloadRevertAndFailure() {
        val t = a.line("明日へ","a su e").tokens.first()
        a.correct(t,"みらい")
        assertEquals("mirai",engine(a.overrides).line("明日へ","a su e").tokens.first().romaji)
        assertEquals("asu",a.line("明日へ","a su e","other").tokens.first().romaji)
        val failed = engine(a.overrides) { throw java.io.IOException() }
        assertThrows(java.io.IOException::class.java) { failed.correct(t,"") }
        assertEquals(a.overrides,failed.overrides)
        a.correct(t,"")
        assertEquals("asu",a.line("明日へ","a su e").tokens.first().romaji)
    }
    @Test fun rubyAnchors() {
        for ((word,sound,parts) in listOf(Triple("逃げ出し","にげだし","に||だ|"),Triple("取り戻す","とりもどす","と||もど|"),
            Triple("お祝い","おいわい","|いわ|"),Triple("明日","あした","あした"),Triple("食べる","たべる","た|"),
            Triple("取あ戻","かあああか","かあああか"))) {
            val ruby = rubyParts(word,sound)
            assertEquals(word,ruby.joinToString("") { it.text })
            assertEquals(parts,ruby.joinToString("|") { it.reading })
        }
    }
    @Test fun explicitKanaAndCandidateRomaji() {
        val line = a.line("抹茶")
        assertNotNull(line.cantoneseTokens)
        a.correct(line.tokens.first(),"まっちゃ")
        assertNull(a.line("抹茶").cantoneseTokens)
        val hints = listOf("まっちゃ","きょう","コーヒー").map { Candidate(it,"词典") }
        val token = Token("茶","ちゃ","ja",readingCandidates=hints)
        assertEquals(listOf("matcha","kyou","koohii"),applyRomaji(listOf(token)).single().readingCandidates.map { it.romaji })
        assertTrue(hints.all { it.romaji.isEmpty() })
    }
    @Test fun dominantLanguageNotTranslation() {
        val ja = a.enrich(listOf(Line("君の光"),Line("世界")))
        assertTrue(ja.all { it.cantoneseTokens == null })
        assertEquals("せかい",ja.last().tokens.single().reading)
        val zh = a.enrich(listOf(Line("我會唱歌"),Line("我愛音樂"),Line("君の光"),Line("Sing",translation="我和你")))
        assertEquals(listOf(true,true,false,false),zh.map { it.cantoneseTokens != null })
        assertNotNull(a.enrich(listOf(Line("世界",language="zh"),Line("君の光"))).first().cantoneseTokens)
    }
    @Test fun contextCandidatesInOrder() {
        for (s in listOf("廣東我","广东我")) assertEquals(listOf("gwong2","dung1","ngo5"),a.line(s).displayTokens.map { it.reading })
        // 「開會」与「會計」重叠：两个词的声调都应排在单字默认候选前。
        assertEquals(listOf("wui2","wui6","wui5"),yue.getAll("開會計")[1].second.take(3))
        val pairs = yue.getAll("銀行行長開會我會唱歌重慶銀行")
        assertEquals(listOf("hong4","haang4","hang4","hang6","hong2","hong6","haang2","hang2","haang1"),pairs[1].second)
        assertEquals(listOf("wui2","wui5","wui6","wui3","kui2","kui3","kwui2"),pairs[5].second)
        assertEquals("wui5",pairs[7].second.first())
        val line = a.line("我 sing Hello，𠮷！")
        assertEquals(line.text,line.displayTokens.joinToString("") { it.text })
        assertEquals("ˈsɪŋ",line.displayTokens.first { it.text == "sing" }.reading)
        assertEquals("",line.displayTokens.first { it.text == "𠮷" }.reading)
    }
    @Test fun yueScopedAndValidated() {
        val t = a.line("我會唱歌").displayTokens.first()
        assertThrows(IllegalArgumentException::class.java) { a.correct(t,"ngoh") }
        assertTrue(a.overrides.scoped.isEmpty())
        a.correct(t," NGO4 ")
        val result = engine(a.overrides).line("我會唱歌")
        assertEquals("ngo4",result.displayTokens.first().reading)
        assertNotEquals("ngo4",result.tokens.first().reading)
        assertEquals("ngo5",a.line("我會唱歌",scope="other").displayTokens.first().reading)
        a.correct(t,"")
        assertEquals("ngo5",a.line("我會唱歌").displayTokens.first().reading)
    }
}

class DictionaryTest {
    @Test fun inventoryAndMetadata() {
        assertEquals(listOf("13108","34787"),sql.query("SELECT count(*) FROM entry GROUP BY word ORDER BY word").flatten())
        assertTrue(sql.query("SELECT license FROM metadata").single().single()!!.contains("CC BY-SA 4.0"))
        assertThrows(Exception::class.java) { sql.execute("CREATE TABLE forbidden(x)") }
    }
    @Test fun exactSubstringAndTypes() {
        val life = dictionary.search("生").entries.first()
        assertTrue("セイ" in life.on && "い.きる" in life.kun)
        assertEquals("生",dictionary.search("生",Kind.KUN).entries.single().text)
        assertEquals("生",dictionary.search("生",Kind.ON).entries.single().text)
        assertTrue(dictionary.search("生",Kind.WORD).entries.all { it.kind == Kind.WORD })
        val tomorrow = dictionary.search("明日").entries
        assertEquals("明日",tomorrow.first().text)
        assertTrue(tomorrow.first().readings.map { it.first }.containsAll(listOf("あした","あす","みょうにち")))
        assertTrue(dictionary.search("日本",Kind.WORD).entries.any { it.text != "日本" && "日本" in it.text })
        for ((q,k) in listOf("いきる" to Kind.KUN,"セイ" to Kind.ON,"あす" to Kind.WORD,"ひ" to Kind.NAME))
            assertTrue(dictionary.search(q,k).entries.let { it.isNotEmpty() && it.all { e -> e.kind == k } })
        assertEquals("あした",dictionary.fallback("明日"))
    }
    @Test fun romajiAndPaging() {
        assertEquals(dictionary.search("そら"),dictionary.search("sora"))
        assertTrue(dictionary.search("sora").entries.any { it.text == "空" })
        val page = dictionary.search("生",Kind.WORD)
        assertEquals(40,page.entries.size)
        assertTrue(page.hasMore)
        assertTrue(page.entries.intersect(dictionary.search("生",Kind.WORD,40).entries.toSet()).isEmpty())
    }
    @Test fun fillOkurigana() {
        assertEquals("い",pickReading("生","い.きる","生"))
        assertEquals("いき",pickReading("生","い・きる","生き"))
        assertEquals("いきる",pickReading("生","い.きる","生む"))
        assertEquals("せい",pickReading("生","-セイ"))
    }
}
