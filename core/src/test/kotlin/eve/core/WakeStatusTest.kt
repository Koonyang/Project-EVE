package eve.core

import kotlin.test.Test
import kotlin.test.assertEquals

class WakeStatusTest {
    private val base = WakeStatusInput(
        ready = true, paused = false, micError = false, listening = false, appInFront = false,
        assistantName = "빌레", reasons = emptySet(), awayRule = true, homeSsid = "home",
        ssid = null, wifiConnected = false, screenOn = false,
    )

    @Test fun `절전 중이면 자는 중`() =
        assertEquals("절전 중이라 자는 중", wakeStatusText(base.copy(asleep = true)))

    @Test fun `등록 안 됐으면 무조건 등록 안내`() =
        assertEquals("목소리 등록이 필요해요", wakeStatusText(base.copy(ready = false, paused = true, listening = true)))

    @Test fun `대화 중이 듣기보다 먼저`() =
        assertEquals("대화 중", wakeStatusText(base.copy(paused = true, listening = true)))

    @Test fun `마이크 오류는 들을 때만`() {
        assertEquals("마이크를 쓸 수 없어 잠시 후 다시 시도", wakeStatusText(base.copy(micError = true, listening = true)))
        assertEquals("대기 중", wakeStatusText(base.copy(micError = true)))
    }

    @Test fun `듣는 중이면 이름과 이유`() {
        val r = ListenReason.entries.first()
        assertEquals("\"빌레\" 듣는 중 · ${r.label}", wakeStatusText(base.copy(listening = true, reasons = setOf(r))))
    }

    @Test fun `집 와이파이 판정`() {
        assertEquals("집이라 쉬는 중", wakeStatusText(base.copy(ssid = "home")))
        assertEquals("집이라 쉬는 중", wakeStatusText(base.copy(ssid = null, wifiConnected = true)))
        assertEquals("대기 중", wakeStatusText(base.copy(ssid = "cafe", wifiConnected = true)))
        assertEquals("대기 중", wakeStatusText(base.copy(ssid = "home", awayRule = false)))
        assertEquals("대기 중", wakeStatusText(base.copy(ssid = "home", homeSsid = null)))
    }

    @Test fun `앱 사용 중과 화면 켜짐`() {
        assertEquals("앱 사용 중이라 쉬는 중", wakeStatusText(base.copy(appInFront = true, ssid = "home")))
        assertEquals("화면이 켜져 있어 쉬는 중", wakeStatusText(base.copy(screenOn = true)))
    }

    @Test fun `호출어 떼기`() {
        assertEquals("알람 맞춰줘", stripWakeName("빌레야, 알람 맞춰줘", "빌레"))
        assertEquals("시간", stripWakeName("  빌레 시간 ", "빌레"))
        assertEquals("알람", stripWakeName("빌레님~ 알람", "빌레"))
        assertEquals("오늘 빌레 어때", stripWakeName("오늘 빌레 어때", "빌레"))
        assertEquals("x", stripWakeName("a.b x", "a.b"))
        assertEquals("axb x", stripWakeName("axb x", "a.b")) // 이름의 특수문자는 글자 그대로
    }
}
