package eve.core

import eve.core.SetupStep.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SetupTest {
    @Test fun stepsComeInOrder() {
        assertEquals(AI, Setup.next(emptySet()))
        assertEquals(PERMISSIONS, Setup.next(setOf(AI)))
        assertEquals(AI, Setup.next(setOf(PERMISSIONS, ASSISTANT)), "먼저 한 게 있어도 빠진 앞 단계부터")
        assertNull(Setup.next(setOf(AI, PERMISSIONS, ASSISTANT)), "선택 기능은 안 해도 끝")
    }

    @Test fun missingPermissionsAreNamedOnce() {
        val needed = linkedMapOf("mic" to "마이크", "cal.read" to "캘린더", "cal.write" to "캘린더")
        assertEquals(listOf("캘린더"), Setup.missing(needed) { it == "mic" })
        assertEquals(emptyList(), Setup.missing(needed) { true })
    }
}
