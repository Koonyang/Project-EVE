package eve.core.axiom

import eve.core.routine.Routine
import eve.core.EveJson
import eve.core.memory.MemoryTopic
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class SuggestionsTest {
    private val day = 24L * 3600 * 1000
    private fun s(id: String, title: String = "'출근' 루틴 만들까요?") =
        Suggestion(id, title, "이유", SuggestionBody.NewRoutine("출근", listOf("출근"), null), 0)

    @Test fun offerSkipsDuplicateAndSnoozed() {
        var b = Suggestions.offer(SuggestionBook(), s("a"), 0)
        b = Suggestions.offer(b, s("b"), 0)
        assertEquals(listOf("a"), b.active.map { it.id })
        b = Suggestions.dismiss(b, "a", 0)
        assertEquals(emptyList(), b.active)
        assertEquals(emptyList(), Suggestions.offer(b, s("c"), 29 * day).active)
        assertEquals(listOf("d"), Suggestions.offer(b, s("d"), 31 * day).active.map { it.id })
    }

    @Test fun acceptRemovesFromActive() {
        val b = Suggestions.offer(SuggestionBook(), s("a"), 0)
        val (after, got) = Suggestions.accept(b, "a")
        assertEquals("a", got!!.id)
        assertEquals(emptyList(), after.active)
        assertNull(Suggestions.accept(after, "zzz").second)
    }

    @Test fun parseRoutineResultValid() {
        val r = EveJson.parseToJsonElement("""{"suggestions":[{"name":"출근 준비","triggers":["출근"],"packageName":"com.x","reason":"평일 7:10마다 실행"}]}""")
        val out = Suggestions.parseRoutineResult(r, 5)
        assertEquals(1, out.size)
        assertEquals("'출근 준비' 루틴 만들까요?", out[0].title)
        assertEquals("평일 7:10마다 실행", out[0].reason)
        assertEquals(SuggestionBody.NewRoutine("출근 준비", listOf("출근"), "com.x"), out[0].body)
    }

    @Test fun parseMemoryTidyValid() {
        val r = EveJson.parseToJsonElement("""{"merges":[{"removeIds":["a","b"],"text":"엄마 생일 5월 3일","topic":"people","reason":"겹침"}]}""")
        val out = Suggestions.parseMemoryTidyResult(r, 5)
        assertEquals("기억 정리: 엄마 생일 5월 3일", out.single().title)
        assertEquals(SuggestionBody.MemoryMerge(listOf("a", "b"), "엄마 생일 5월 3일", MemoryTopic.PEOPLE), out.single().body)
    }

    @Test fun parseIgnoresMalformed() {
        assertEquals(emptyList(), Suggestions.parseRoutineResult(null, 0))
        assertEquals(emptyList(), Suggestions.parseRoutineResult(EveJson.parseToJsonElement("""{"x":1}"""), 0))
        assertEquals(emptyList(), Suggestions.parseRoutineResult(EveJson.parseToJsonElement("""{"suggestions":"no"}"""), 0))
        val mixed = EveJson.parseToJsonElement("""{"suggestions":[{"triggers":["a"]},{"name":"ok"}]}""")
        assertEquals(listOf("'ok' 루틴 만들까요?"), Suggestions.parseRoutineResult(mixed, 0).map { it.title })
        val badTopic = EveJson.parseToJsonElement("""{"merges":[{"removeIds":["a"],"text":"t","topic":"alien"},{"removeIds":[],"text":"u","topic":"prefs"}]}""")
        assertEquals(listOf("기억 정리: u"), Suggestions.parseMemoryTidyResult(badTopic, 0).map { it.title })
    }

    @Test fun decodeCorruptIsEmpty() {
        assertEquals(SuggestionBook(), Suggestions.decode("{{"))
        val b = Suggestions.offer(SuggestionBook(), s("a"), 0)
        assertEquals(b, Suggestions.decode(Suggestions.encode(b)))
    }

    @Test fun skipsRoutinesThatAlreadyExist() {
        val mine = listOf(Routine("1", "이어보기", listOf("영상"), "com.yt", emptyList()))
        fun new(name: String, pkg: String? = null) = Suggestion(name, name, "", SuggestionBody.NewRoutine(name, listOf(name), pkg), 0)
        val merge = Suggestion("m", "기억", "", SuggestionBody.MemoryMerge(listOf("a"), "x", MemoryTopic.MISC), 0)
        val out = Suggestions.withoutExisting(
            listOf(new("유 튜브"), new("영상"), new("다른 이름", "com.yt"), new("카톡"), merge), mine,
        ) { if (it == "com.yt") "유튜브" else null }
        assertEquals(listOf("카톡", "m"), out.map { it.id })
    }
}
