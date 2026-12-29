package eve.core

/** 연락처에서 이름 찾기. 띄어쓰기·기호·낱말 순서가 달라도 같은 이름으로 본다. */
object ContactSearch {
    private const val MAX = 5

    /** find_contact 결과. [all]은 이름과 번호. */
    fun find(query: String, all: List<Pair<String, String>>): String {
        val hits = match(query, all.map { it.first }.distinct()).toSet()
        val found = all.filter { it.first in hits }.map { (n, p) -> "$n: ${p.filter { it.isDigit() || it == '+' }}" }.distinct()
        if (found.isEmpty()) return SimilarContacts.notFound(query, all.map { it.first })
        val more = if (found.size > MAX) "\n이 밖에 ${found.size - MAX}개 더 있음. 이 중에 없으면 이름을 더 자세히 물어봐" else ""
        return found.take(MAX).joinToString("\n") + more
    }

    /** 확실히 맞는 이름들. 이름이 똑같은 것을 앞에 둔다. 말끝의 "님"과 "씨"는 이름이 아니다. */
    internal fun match(query: String, names: List<String>): List<String> {
        val words = query.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        fun hits(words: List<String>): List<String> {
            val whole = Near.norm(words.joinToString(""))
            if (whole.isEmpty()) return emptyList()
            return names.filter { n -> Near.norm(n).let { name -> whole in name || words.all { Near.norm(it) in name } } }
                .sortedBy { if (Near.norm(it) == whole) 0 else 1 }
        }
        return hits(words).ifEmpty { hits(words.filter { it != "님" && it != "씨" }.map { w -> if (w.length > 2 && w.last() in "님씨") w.dropLast(1) else w }) }
    }
}
