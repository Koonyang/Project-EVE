package eve.core

data class AppEntry(val label: String, val packageName: String)

private fun norm(s: String) = s.lowercase().filterNot { it.isWhitespace() }

/** 정확 일치 > 접두 > 포함 > 편집거리 ≤ 2. 같은 등급이면 라벨이 짧은 쪽, 그다음 목록 순. */
fun matchApp(query: String, apps: List<AppEntry>): AppEntry? {
    val q = norm(query)
    if (q.isEmpty()) return null
    val normed = apps.map { it to norm(it.label) }
    fun best(pred: (String) -> Boolean) =
        normed.filter { pred(it.second) }.minByOrNull { it.second.length }?.first
    return best { it == q }
        ?: best { it.startsWith(q) }
        ?: best { it.contains(q) }
        ?: normed.map { it to editDistance(q, it.second) }
            .filter { it.second <= 2 }
            .minByOrNull { it.second }?.first?.first
}

internal fun editDistance(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val cur = IntArray(b.length + 1)
        cur[0] = i
        for (j in 1..b.length) {
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        prev = cur
    }
    return prev[b.length]
}
