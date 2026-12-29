package eve.core.voice

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InterruptTest {
    @Test fun caughtWordStopsTheWork() = runTest {
        var finished = false
        assertEquals("빌레", doUntil({ delay(100); "빌레" }) { delay(1_000); finished = true })
        assertFalse(finished)
        assertEquals(100, currentTime)
    }

    @Test fun finishedWorkStopsWatching() = runTest {
        assertNull(doUntil<String>({ awaitCancellation() }) { delay(1_000) })
        assertEquals(1_000, currentTime)
    }

    @Test fun brokenWatchDoesNotCutTheWork() = runTest {
        var done = 0
        assertNull(doUntil<String>({ null }) { delay(1_000); done++ })
        assertNull(doUntil<String>({ error("모델 오류") }) { delay(1_000); done++ })
        assertEquals(2, done)
    }

    @Test fun keepsOnlyWhatFollowsTheLastName() {
        assertEquals("아니 8시로 해줘", Heard("오전 7시에 맞췄 빌레야, 아니 8시로 해줘").afterName("빌레")?.text)
        assertEquals("", Heard("맞췄어요 빌레").afterName("빌레")?.text)
        assertNull(Heard("맞췄어요 그만").afterName("빌레"))
        assertEquals(Heard("그만", listOf("그만해")), Heard("했어 빌레 그만", listOf("해서 빌레 그만해", "했어 그만")).afterName("빌레"))
    }

    @Test fun quietWords() {
        for (t in listOf("그만", "그만해.", "이제 그만", "됐어", "알았어 됐어", "조용히 해줘", "멈춰", "좀 조용히 해")) assertTrue(wantsQuiet(t), t)
        for (t in listOf("알람 그만", "음악 멈춰", "그만 알려주고 문자 보내줘", "8시로 해줘", "")) assertFalse(wantsQuiet(t), t)
    }
}
