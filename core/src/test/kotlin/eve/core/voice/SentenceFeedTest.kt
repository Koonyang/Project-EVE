package eve.core.voice

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class SentenceFeedTest {
    /** 글자 하나씩 늘려 가며 흘려보내고 나온 조각을 모은다. */
    private fun run(text: String, min: Int = 40): List<String> {
        val f = SentenceFeed(min)
        return (1..text.length).flatMap { f.draft(text.take(it)) } + f.finish(text)
    }

    @Test fun firstSentenceGoesOutBeforeTheRest() {
        val f = SentenceFeed()
        assertEquals(emptyList(), f.draft("네, 좋아요."))
        assertEquals(listOf("네, 좋아요."), f.draft("네, 좋아요. 그"))
        assertEquals(listOf("그럼 갈까요?"), f.finish("네, 좋아요. 그럼 갈까요?"))
    }

    @Test fun nothingIsLostOrRepeated() {
        val t = "첫 문장이에요. 둘째 문장은 조금 더 길게 써 볼게요. 셋째도 있어요!\n넷째는 줄이 바뀌었어요. 끝"
        assertEquals(cleanForSpeech(t).filterNot { it.isWhitespace() }, run(t).joinToString("").filterNot { it.isWhitespace() })
    }

    @Test fun laterShortSentencesAreJoined() =
        assertEquals(listOf("가.", "나. 다. 라."), run("가. 나. 다. 라."))

    @Test fun decimalsAndListNumbersAreNotCut() {
        assertEquals(listOf("3.5도예요."), run("3.5도예요."))
        assertEquals(listOf("순서예요.", "우유 빵"), run("순서예요.\n1. 우유\n2. 빵").map { it.replace("\n", " ") })
    }

    @Test fun codeIsNotRead() =
        assertEquals(listOf("이렇게요.", "끝이에요."), run("이렇게요.\n```\nval a = 1. b\n```\n끝이에요.", min = 1))

    @Test fun rewrittenAnswerIsReadFromTheStart() {
        val f = SentenceFeed()
        f.draft("음 그러니까. 다")
        assertEquals(listOf("다른 답이에요."), f.draft("다른 답이에요. 네"))
    }

    @Test fun resetForgetsDraft() {
        val f = SentenceFeed()
        f.draft("찾아볼게요. 잠"); f.reset()
        assertEquals(listOf("찾았어요."), f.finish("찾았어요."))
    }

    @Test fun replyWithoutDraftIsReadWhole() = assertEquals(listOf("안녕하세요. 반가워요."), SentenceFeed().finish("안녕하세요. 반가워요."))
}
