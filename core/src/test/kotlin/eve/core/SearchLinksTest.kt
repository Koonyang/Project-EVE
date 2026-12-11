package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class SearchLinksTest {
    @Test fun youtube() = assertEquals(
        "https://www.youtube.com/results?search_query=%EB%B0%A4%EC%88%98%EB%A1%9D",
        searchUrl("유튜브", "밤수록"))

    @Test fun aliasCaseInsensitive() =
        assertTrue(searchUrl("YouTube", "a b")!!.endsWith("search_query=a+b"))

    @Test fun naverMap() = assertEquals(
        "nmap://search?query=cafe&appname=dev.eve.assistant", searchUrl("네이버 지도", "cafe"))

    @Test fun unknown() = assertNull(searchUrl("넷플릭스", "x"))
}
