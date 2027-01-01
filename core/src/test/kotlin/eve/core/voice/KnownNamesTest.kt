package eve.core.voice

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class KnownNamesTest {
    private val names = listOf(
        KnownName("침착맨", "전에 찾은 말"), KnownName("당근", "앱"), KnownName("원신 출석", "루틴"), KnownName("다이소 멤버십", "혜택"), KnownName("배달의민족", "앱"),
    )

    private fun near(text: String, vararg others: String) = KnownNames.near(Heard(text, others.toList()), names).map { it.said to it.known.name }

    @Test fun findsNamesThatSoundAlike() {
        assertEquals(listOf("침착멘" to "침착맨"), near("유튜브에서 침착멘 틀어줘"))
        assertEquals(emptyList(), near("침 착맨을 검색해 줘"), "띄어쓰기만 다르면 맞게 들은 것")
        assertTrue("원신 출석" in near("원씬 출석 해줘").map { it.second })
        assertTrue("다이소 멤버십" in near("다이서 멤버쉽 보여줘").map { it.second })
    }

    @Test fun rightOrUnrelatedWordsGiveNothing() {
        for (t in listOf("유튜브에서 침착맨 틀어줘", "내일 아침 일곱 시에 깨워줘", "엄마한테 늦는다고 문자 보내줘", "오늘 날씨 어때", "당근 열어줘")) assertEquals(emptyList(), near(t), t)
        assertEquals(emptyList(), near("침착멘 틀어줘", "침착맨 틀어줘"), "다른 후보에 이미 있으면 그걸 보면 된다")
    }

    @Test fun hintsAreCleanAndLimited() {
        assertEquals(listOf("침착맨", "당근"), KnownNames.hints(listOf(" 침착맨 ", "당근", "침착맨", "a", "1234")))
        assertEquals(300, KnownNames.hints(List(1000) { "이름$it" }).size)
    }

    @Test fun learnsOnlyTypedOrCorrectedSearches() {
        assertEquals(listOf("침착맨"), SearchedNames.learn(emptyList(), "침착맨", Heard("유튜브에서 침착멘 틀어줘")))
        assertEquals(emptyList(), SearchedNames.learn(emptyList(), "침착멘", Heard("유튜브에서 침 착멘 틀어줘")))
        assertEquals(listOf("아이유", "침착맨"), SearchedNames.learn(listOf("침착맨", "아이유"), "아이유", null))
        assertEquals(60, (1..100).fold(emptyList<String>()) { l, i -> SearchedNames.learn(l, "노래 $i", null) }.size)
    }

    @Test fun noteCarriesNamesAndSearchAdvice() {
        val note = Heard("침착멘 틀어줘").note(listOf(NearName("침착멘", names[0])))
        assertTrue("\"침착멘\" → \"침착맨\"(전에 찾은 말)" in note, note)
        assertTrue("web_search" in note)
        assertFalse("→" in Heard("불 켜줘").note())
    }
}
