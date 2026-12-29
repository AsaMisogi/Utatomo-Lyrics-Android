package `fun`.asogi.utatomo.core.language

import `fun`.asogi.utatomo.core.model.Token

private fun distance(a: String, b: String): Int {
    var row = IntArray(b.length+1) { it }
    for (i in a.indices) {
        val next = IntArray(row.size)
        next[0] = i+1
        for (j in b.indices) next[j+1] = minOf(next[j]+1,row[j+1]+1,row[j]+if (a[i]==b[j]) 0 else 1)
        row = next
    }
    return row.last()
}

private data class Path(val cost: Int, val value: String, val rest: Path?)

// 保留最优及次优两条路径：若两条成本相差不足 0.5，唱法可能落在相邻词，整句回退。
// 成本乘 10 以整数比较，避免 0.2 的惩罚在长句累积浮点误差。
fun alignReading(tokens: List<Token>, supplied: String): List<String>? {
    val actual = readingKana(supplied)
    if (actual.isEmpty() || actual.length > 300 || tokens.size > 100 || tokens.any { it.language == "en" }) return null
    val target = phonetic(actual)
    val expected = tokens.map { t ->
        hira(if (han.containsMatchIn(t.text)) t.reading else t.text).filter { it in 'ぁ'..'ゖ' || it == 'ー' }
    }
    val groups = tokens.map { token ->
        Regex("[㐀-鿿々]+|[^㐀-鿿々]+").findAll(hira(token.text)).map { phonetic(it.value) }.toList()
    }
    val memo = mutableMapOf<Pair<Int,Int>,List<Path>>()
    fun solve(i: Int, start: Int): List<Path> = memo.getOrPut(i to start) {
        if (i == tokens.size) return@getOrPut if (start == target.length) listOf(Path(0,"",null)) else emptyList()
        val guess = phonetic(expected[i])
        val choices = mutableListOf<Pair<Int,Int>>()
        if (han.containsMatchIn(tokens[i].text)) {
            val limit = minOf(target.length,start+maxOf(12,guess.length+6))
            // 每段连续汉字可占 1–24 拍，送假名必须原位匹配；合并等价终点，避免正则回溯。
            var ends = setOf(start)
            for (part in groups[i]) {
                ends = if (han.containsMatchIn(part)) {
                    ends.flatMap { it+1..minOf(it+24,limit) }.toSet()
                } else ends.filter { it+part.length <= limit && target.startsWith(part,it) }
                    .map { it+part.length }.toSet()
                if (ends.isEmpty()) break
            }
            for (end in ends) {
                val value = target.substring(start,end)
                choices += end to if (value == guess) 0 else 10*distance(guess,value)+2
            }
        } else {
            val options = mutableSetOf(guess)
            if (tokens[i].pos == "助詞") particles[guess]?.let { options += it }
            for (value in options) if (target.startsWith(value,start)) choices += (start+value.length) to 0
        }
        choices.flatMap { (end,cost) ->
            solve(i+1,end).map { tail -> Path(cost+tail.cost,actual.substring(start,end),tail) }
        }.sortedBy { it.cost }.take(2)
    }
    val paths = solve(0,0)
    val best = paths.firstOrNull() ?: return null
    if (best.cost > maxOf(60.0,expected.sumOf { it.length }*3.5) ||
        (paths.size > 1 && paths[1].cost-best.cost < 5)) return null
    return generateSequence(best) { it.rest }.take(tokens.size).map { it.value }.toList()
}
