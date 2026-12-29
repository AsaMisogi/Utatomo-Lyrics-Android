package `fun`.asogi.utatomo.core.language

import `fun`.asogi.utatomo.core.model.glyphs
import java.nio.ByteBuffer
import java.nio.ByteOrder

// 与 scripts/sync_desktop_assets.py 共用的偏移表。只用绝对读取，不共享可变 position。
private class Records(private val data: ByteBuffer, private val base: Int, magic: String) {
    val count = data.getInt(base+4)
    fun start(i: Int) = base + data.getInt(base+8+4*i)
    init {
        require(data.ascii(base,4) == magic && count >= 0 && start(count) <= data.limit())
    }
    operator fun get(i: Int) = data.ascii(start(i), start(i+1)-start(i))
}

private fun ByteBuffer.ascii(start: Int, size: Int) = buildString(size) {
    for (i in start until start+size) append(this@ascii[i].toInt().toChar())
}
private fun ByteBuffer.byte(i: Int) = get(i).toInt() and 255
private fun ByteBuffer.short(i: Int) = getShort(i).toInt() and 65535

class CmuDict(buffer: ByteBuffer) {
    private val data = buffer.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
    private val words = Records(data, 0, "CMU1")
    private val symbols = Records(data, words.start(words.count), "PHN1")
    val size get() = words.count

    // 词头有序，变体保留原始顺序。每个音素一个字节，重音数字是音素表的一部分。
    fun variants(text: String): List<List<String>> {
        val key = text.lowercase().replace('’', '\'')
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo+hi) ushr 1
            var p = words.start(mid)
            val word = data.ascii(p+1, data.byte(p))
            when {
                word < key -> lo = mid+1
                word > key -> hi = mid
                else -> {
                    p += word.length+1
                    val end = words.start(mid+1)
                    return buildList {
                        while (p < end) add(List(data.byte(p++)) { symbols[data.byte(p++)] })
                    }
                }
            }
        }
        return emptyList()
    }
}

private val ipa = "AA AE AH AO AW AY B CH D DH EH ER EY F G HH IH IY JH K L M N NG OW OY P R S SH T TH UH UW V W Y Z ZH"
    .split(" ").zip("ɑ æ ʌ ɔ aʊ aɪ b tʃ d ð ɛ ɝ eɪ f ɡ h ɪ i dʒ k l m n ŋ oʊ ɔɪ p ɹ s ʃ t θ ʊ u v w j z ʒ".split(" ")).toMap()
private val onsets = "PR PL BR BL TR DR KR KL GR GL FR FL THR SHR SP ST SK SM SN SL SW TW KW SPR STR SKR SPL SKW"
    .split(" ").toSet()

fun toIpa(phones: List<String>): String {
    val stress = Array(phones.size) { "" }
    var previous = -1
    for ((i, p) in phones.withIndex()) {
        if (p.last() !in '0'..'2') continue
        if (p.last() != '0') {
            // 从上一个元音后向右试切，首个合法组合就是最长合法声母。
            val start = when {
                previous < 0 -> 0
                previous == i-1 -> i
                else -> (previous+1 until i-1).firstOrNull {
                    phones.subList(it,i).joinToString("") in onsets
                } ?: (i-1)
            }
            stress[start] = if (p.last() == '1') "ˈ" else "ˌ"
        }
        previous = i
    }
    return buildString {
        for ((i,p) in phones.withIndex()) {
            val base = p.trimEnd('0','1','2')
            append(stress[i])
            append(when(p) { "AH0" -> "ə"; "ER0" -> "ɚ"; else -> ipa[base] ?: base.lowercase() })
        }
    }
}

class JyutpingTrie(buffer: ByteBuffer) {
    private val data = buffer.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
    private val values = 12+14*data.getInt(4)
    private val sounds = Records(data, values+data.getInt(8), "SYL1")
    init { require(data.ascii(0,4) == "JYP1") }

    private fun child(node: Int, cp: Int): Int {
        var lo = data.getInt(node+4)
        var hi = lo + data.short(node+8)
        while (lo < hi) {
            val mid = (lo+hi) ushr 1
            val p = 12+mid*14
            val key = data.getInt(p)
            when {
                key < cp -> lo = mid+1
                key > cp -> hi = mid
                else -> return p
            }
        }
        return -1
    }

    fun getAll(text: String): List<Pair<String,List<String>>> {
        val chars = text.glyphs()
        val buckets = List(chars.size) { sortedMapOf<Int, MutableList<String>>(reverseOrder()) }
        // 每个字都重新从根出发，保留相互覆盖的所有词。长词优先，同长按左端和原词典顺序。
        for (i in chars.indices) {
            var node = 12
            for (j in i until chars.size) {
                node = child(node, chars[j].codePointAt(0))
                if (node < 0) break
                var p = values+data.getInt(node+10)
                repeat(data.byte(p++)) {
                    for (k in i..j) buckets[k].getOrPut(j-i) { mutableListOf() }.add(sounds[data.short(p)].also { p+=2 })
                }
            }
        }
        return chars.mapIndexed { i, c -> c to buckets[i].values.flatten().distinct() }
    }
}

fun normalizeJyutping(value: String): String {
    val sound = value.trim().lowercase().replace(Regex("""\s+"""), " ")
    require(sound.isEmpty() || sound.matches(Regex("[a-z]+[1-6](?: [a-z]+[1-6])*"))) {
        "粤拼请使用字母和 1–6 声调数字，例如 ngo5"
    }
    return sound
}
