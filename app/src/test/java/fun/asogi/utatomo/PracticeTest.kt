package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.core.editing.*
import `fun`.asogi.utatomo.core.model.*
import org.junit.Assert.*
import org.junit.Test

class PracticeTest {
    private val a = engine()
    private fun source(text: String) = a.enrich(listOf(Line(text,0,3000,
        text.glyphs().mapIndexed { i,c -> Word(i*200L,i*200L+150,c) },translation="原译文")),"test").single()

    @Test fun editReloadAndRestore() {
        val line = source("知ってるよ")
        val parts = listOf(Part("知って",reading="しって"),Part("るよ",roman="ruyo"))
        val grouped = a.edit(line,Edit(parts=parts,cuts=listOf(3),notes=listOf("换气")))
        assertEquals(listOf("shitte","ruyo"),grouped.tokens.map { it.romaji })
        assertEquals(listOf(Ruby("知って","しって")),grouped.tokens.first().rubyParts)
        assertEquals(line.words,grouped.words)
        assertEquals("知って/るよ",grouped.segments.original)
        assertEquals(grouped,a.edit(source(line.text),grouped.segments))
        val changed = a.edit(grouped,grouped.segments.copy(parts=listOf(parts.first(),Part("るよ",reading="るよ",roman="RU YO"))))
        assertEquals(listOf(0,3),changed.tokens.map { it.tokenStart })
        assertEquals("RU YO",changed.tokens.last().romaji)
        val restored = a.edit(changed,Edit())
        assertEquals(line.tokens,restored.tokens)
        assertEquals(listOf("换气"),restored.segments.notes)
        assertNull(restored.editSource)
    }
    @Test fun editedTextDowngradesButClearKeepsAnchor() {
        val line = source("青空")
        val blank = a.edit(line,Edit(clearText=true,notes=listOf("间奏")))
        assertEquals("",blank.text)
        assertTrue(blank.words.isEmpty())
        assertEquals(line.start,blank.start)
        assertEquals(line.end,blank.end)
        val new = a.edit(blank,Edit(original="晴れ/た"))
        assertEquals("晴れた",new.text)
        assertEquals("line",new.timing)
        assertEquals(listOf(2),new.breaks)
        assertEquals(line.words,a.edit(new,Edit()).words)
        assertEquals("none",applyText(Line("青空"),Edit(original="晴れた")).timing)
    }
    @Test fun notesPreserveCurrentTranslationAndReading() {
        val cut = applyText(source("青空"),Edit(original="青/空"))
        val updated = cut.copy(translation="新的译文",tokens=listOf(Token("青空","そら")))
        val tagged = applyText(updated,cut.segments.copy(notes=listOf("弱起")))
        assertEquals("新的译文",tagged.translation)
        assertEquals("そら",tagged.tokens.single().reading)
        assertEquals(cut.words,tagged.words)
        assertEquals(listOf("轻唱","尾音"),noteTags(listOf(" 轻唱 ","","尾音","轻唱")))
        assertEquals(1,noteTags(listOf("𠮷".repeat(80))).size)
        for (tags in listOf(listOf("a\nb"),listOf("x".repeat(81)),(0..16).map { it.toString() }))
            assertThrows(IllegalArgumentException::class.java) { noteTags(tags) }
    }
    @Test fun chineseToJapaneseAndBack() {
        val line = source("我唱歌").copy(language="zh")
        for (draft in listOf(Edit(original="君の歌"),Edit(parts=listOf(Part("君の歌")),readingSystem="jyutping"))) {
            val changed = a.edit(line,draft)
            assertNull(changed.cantoneseTokens)
            assertEquals("kiminouta",changed.tokens.joinToString("") { it.romaji })
            assertEquals(changed.tokens,a.edit(line,changed.segments).tokens)
            assertEquals(line.cantoneseTokens,a.edit(changed,Edit()).cantoneseTokens)
        }
        val mixed = source("明日 sing")
        val ja = a.edit(mixed,Edit(parts=listOf(Part("明日",reading="あした"),Part(" "),Part("sing")),readingSystem="jyutping"))
        assertNull(ja.cantoneseTokens)
        assertEquals("ashita",ja.tokens.first().romaji)
        assertEquals("ˈsɪŋ",ja.tokens.last().reading)
        assertEquals(mixed.words,ja.words)
    }
    @Test fun wholeLineNotesRetainWordStructure() {
        val grouped = a.edit(source("晴れた日"),Edit(parts=listOf(Part("晴れた",reading="はれた"),Part("日"))))
        val whole = a.edit(grouped,grouped.segments.copy(cuts=listOf(3),kana="はれた/ひ"))
        val noted = a.edit(whole,whole.segments.copy(notes=listOf("弱起")))
        assertEquals(grouped.tokens,noted.tokens)
        assertEquals("はれた/ひ",noted.segments.kana)
        assertEquals(listOf(3),noted.breaks)
        assertEquals("晴れた日",noted.text)
    }
    @Test fun movedLegacyOverrideCanReset() {
        a.correct(source("君の光").tokens.last(),"あかり")
        val line = source("君の光")
        val part = Part("光",origin=line.tokens.lastIndex)
        val clipped = a.edit(line,Edit(parts=listOf(part)))
        assertNull(clipped.cantoneseTokens)
        assertEquals("あかり",clipped.tokens.single().reading)
        assertEquals(0,clipped.tokens.single().tokenStart)
        val reset = a.edit(clipped,Edit(parts=listOf(part.copy(reading=""))))
        assertEquals("ひかり",reset.tokens.single().reading)
        assertEquals(line.words,a.edit(reset,Edit()).words)
    }
    @Test fun literalSlashAndSupplementaryCharacters() {
        val line = source("𠮷/A")
        val cut = a.edit(line,Edit(parts=listOf(Part("𠮷/"),Part("A")),cuts=listOf(2)))
        assertEquals("𠮷/A",cut.text)
        assertEquals("𠮷//A",cut.segments.original)
        assertEquals(2,cut.tokens.last().tokenStart)
        assertEquals(line.words,cut.words)
        assertEquals(listOf(2),a.edit(cut,cut.segments).breaks)
    }
    @Test fun invalidToneAndBoundaries() {
        val line = source("我唱")
        val draft = Edit(parts=listOf(Part("我唱")))
        for (v in listOf(Edit(readingSystem="jyutping",parts=listOf(Part("我",reading="ngoh"))),
            draft.copy(cuts=listOf(1,1)),draft.copy(cuts=listOf(2)),Edit(parts=listOf(Part(""))),
            Edit(kana="か//な"),Edit(roman="x".repeat(2001)),Edit(original="新\n词")))
            assertThrows(IllegalArgumentException::class.java) { editFields(line,v) }
    }
    @Test fun structureHistoryAndCuts() {
        val line = a.edit(source("青空"),Edit(kana="そ/ら",parts=listOf(Part("青空"))))
        val draft = WordEditor(line)
        draft.toggleCut(1)
        assertEquals("そ/ら",draft.fields().kana)
        draft.split(1)
        assertEquals("",draft.fields().kana)
        assertEquals(listOf("青","空"),draft.parts.map { it.text })
        draft.select(1)
        draft.toggleCut()
        assertTrue(draft.fields().cuts.isEmpty())
        draft.undo()
        draft.select(0)
        draft.merge()
        assertEquals(listOf(1),draft.fields().cuts)
        draft.add("君")
        draft.setReading("きみ","kimi")
        assertEquals("君",draft.parts.last().text)
        draft.remove()
        draft.remove()
        assertTrue(a.edit(line,draft.fields()).segments.clearText)
        draft.undo()
        assertEquals("青空",draft.parts.single().text)
        repeat(33) { draft.toggleCut(1) }
        repeat(32) { assertTrue(draft.canUndo); draft.undo() }
        assertFalse(draft.canUndo)
    }
    @Test fun switchAndTextInvalidation() {
        val line = source("我唱歌")
        val editor = WordEditor(line)
        editor.select(1)
        editor.toggleCut()
        editor.setReading("coeng3")
        editor.setText("歌")
        assertNull(editor.parts[1].reading)
        assertEquals(listOf(1),editor.fields().cuts)
        editor.switchSystem()
        assertEquals("default",editor.system)
        editor.undo()
        assertEquals("jyutping",editor.system)
    }
}
