package eve.core.voice

import eve.core.SimilarContacts
import eve.core.editDistance

/** 폰이 아는 이름 하나. [kind]는 AI에 알려 줄 종류("앱", "루틴", "혜택", "전에 찾은 말"). */
data class KnownName(val name: String, val kind: String)

/** 들은 말 [said]와 소리가 비슷한 이름. */
data class NearName(val said: String, val known: KnownName)

/** 인식기가 고유명사를 비슷한 소리의 흔한 말로 적는 것을 바로잡는다. */
object KnownNames {
    private const val MAX_HINTS = 300
    private const val MAX_NEAR = 5
    private const val MAX_WORDS = 3
    /** 너무 짧은 이름은 아무 말과나 비슷하다. */
    private const val MIN_SOUNDS = 4
    private val PARTICLE = Regex("(에서|에게|한테|으로|이랑|하고|까지|부터|을|를|이|가|은|는|의|에|로|랑|와|과|도|만|좀)$")

    /** 인식기에 미리 알려 줄 이름들. 앞에 있는 것이 먼저다. */
    fun hints(names: List<String>): List<String> =
        names.asSequence().map { it.trim() }.filter { it.length in 2..30 && it.any(Char::isLetter) }.distinct().take(MAX_HINTS).toList()

    /** [heard]의 낱말(세 개까지 붙여서)과 소리가 비슷한 이름. 제대로 들은 이름은 넣지 않는다. */
    fun near(heard: Heard, names: List<KnownName>): List<NearName> {
        val known = names.distinctBy { it.name }.map { it to SimilarContacts.jamo(it.name) }.filter { it.second.length >= MIN_SOUNDS }
        val exact = known.map { it.second }.toSet()
        val right = (listOf(heard.text) + heard.others).flatMap(::spans).filter { (_, s) -> s in exact }.map { it.second }.toSet()
        return spans(heard.text).filter { (_, s) -> s !in exact }.flatMap { (said, s) ->
            known.filter { it.second !in right }.mapNotNull { (k, sound) ->
                val limit = maxOf(1, sound.length * 3 / 10)
                if (kotlin.math.abs(sound.length - s.length) > limit) return@mapNotNull null
                editDistance(s, sound).takeIf { it <= limit }?.let { Triple(NearName(said, k), it.toDouble() / sound.length, k.name) }
            }
        }.sortedBy { it.second }.distinctBy { it.third }.take(MAX_NEAR).map { it.first }
    }

    /** 이어진 낱말 묶음과 그 소리. 조사는 뗀 것도 본다. */
    private fun spans(text: String): List<Pair<String, String>> {
        val words = text.split(Regex("\\s+")).map { w -> w.trim { !it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
        return words.indices.flatMap { i ->
            (1..MAX_WORDS).filter { i + it <= words.size }.flatMap { n ->
                val said = words.subList(i, i + n).joinToString(" ")
                listOf(said, said.replace(PARTICLE, ""))
            }
        }.distinct().map { it to SimilarContacts.jamo(it) }.filter { it.second.length >= MIN_SOUNDS - 1 }
    }
}

/**
 * 앱에서 찾은 검색어. 다음에 같은 이름을 잘못 들었을 때 쓴다. 최근 것이 앞이다.
 * 잘못 들은 말을 그대로 찾은 것까지 배우면 계속 틀리니, 타자로 친 것과 AI가 들은 말에서 고친 것만 넣는다.
 */
object SearchedNames {
    private const val MAX = 60

    fun learn(old: List<String>, query: String, heard: Heard?): List<String> {
        val q = query.trim().replace(Regex("\\s+"), " ")
        if (q.length !in 2..30) return old
        if (heard != null && squeeze(q) in squeeze(heard.text)) return old
        return (listOf(q) + old.filter { squeeze(it) != squeeze(q) }).take(MAX)
    }

    private fun squeeze(s: String) = s.filterNot { it.isWhitespace() }.lowercase()
}
