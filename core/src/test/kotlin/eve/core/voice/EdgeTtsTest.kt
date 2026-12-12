package eve.core.voice

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EdgeTtsTest {
    // 기대값: 파이썬 edge-tts 7.4.2 generate_sec_ms_gec_v2(t)
    @Test fun gecTokenMatchesReference() {
        assertEquals(
            "2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2",
            EdgeTts.secMsGec(1700000000),
        )
        assertEquals(
            "DBE532B022E6E31D-8606767F2A266492EF26583C68B7088D08CBE3B2D1FAEC1E4C0F68B771D0A595",
            EdgeTts.secMsGec(1765500000),
        )
        assertEquals(
            "99E54519B490BE5C-E162DB0977FBDCB9B86DD8148BF1BCDC3C0303176CE39852A42B415935C20654",
            EdgeTts.secMsGec(1800000123),
        )
    }

    @Test fun voiceNameExpands() {
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (ko-KR, SunHiNeural)",
            EdgeTts.voiceName("ko-KR-SunHiNeural"),
        )
    }

    @Test fun ssmlEscapesText() {
        val s = EdgeTts.ssml("A<B & 'c'", "ko-KR-SunHiNeural", 10)
        kotlin.test.assertTrue("A&lt;B &amp; &apos;c&apos;" in s)
        kotlin.test.assertTrue("rate='+10%'" in s)
    }

    @Test fun parsesFrames() {
        assertEquals("turn.end", EdgeTts.textPath("X-RequestId:abc\r\nPath:turn.end\r\n\r\n{}"))
        val header = "X-RequestId:abc\r\nContent-Type:audio/mpeg\r\nPath:audio\r\n".toByteArray()
        val frame = byteArrayOf(0, header.size.toByte()) + header + byteArrayOf(1, 2, 3)
        assertContentEquals(byteArrayOf(1, 2, 3), EdgeTts.binaryAudio(frame))
        val other = "Path:other\r\n".toByteArray()
        assertNull(EdgeTts.binaryAudio(byteArrayOf(0, other.size.toByte()) + other + byteArrayOf(1)))
    }
}
