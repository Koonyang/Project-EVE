package eve.core.aware

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class BlockSequenceTest {
    @Test fun moreOptions() = assertEquals("옵션 더보기", BlockSequence.target(root(btn(desc = "옵션 더보기"), btn(desc = "전화")), 0)?.contentDesc)
    @Test fun blockMenu() = assertNotNull(BlockSequence.target(root(btn(text = "번호 차단")), 1))
    @Test fun blockMenuClickableParent() = assertEquals(true,
        BlockSequence.target(root(node(clickable = true, children = listOf(node(text = "차단")))), 1)?.clickable)
    @Test fun unblockIsNotBlock() = assertNull(BlockSequence.target(root(btn(text = "차단 해제")), 1))
    @Test fun confirmPrefersBottom() = assertEquals(900,
        BlockSequence.target(root(btn(text = "차단", bottom = 300), btn(text = "차단", bottom = 900)), 2)?.bounds?.get(3))
    @Test fun missingReturnsNull() = assertNull(BlockSequence.target(root(btn(text = "보내기")), 0))
}
