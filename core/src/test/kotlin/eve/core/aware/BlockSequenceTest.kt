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
    @Test fun longBubbleNotBlockMenu() = assertNull(BlockSequence.target(root(btn(text = "(광고) 특가 세일! 무료수신차단 080-123-4567")), 1))
    @Test fun deleteOrReportNotBlockMenu() {
        assertNull(BlockSequence.target(root(btn(text = "차단 및 삭제")), 1))
        assertNull(BlockSequence.target(root(btn(text = "차단 및 신고")), 1))
    }
    @Test fun reportCheckboxFound() = assertNotNull(BlockSequence.reportToggle(root(
        node(text = "스팸으로 신고", clickable = true, checked = true), btn(text = "확인"))))
    @Test fun uncheckedReportIgnored() = assertNull(BlockSequence.reportToggle(root(node(text = "스팸으로 신고", clickable = true))))
    @Test fun conversationHasInput() {
        kotlin.test.assertTrue(BlockSequence.isConversation(root(btn(desc = "옵션 더보기"), node(text = "메시지 입력", editable = true))))
        kotlin.test.assertFalse(BlockSequence.isConversation(root(btn(desc = "옵션 더보기"), node(text = "대화 목록"))))
    }
    @Test fun blockedMenuDetected() {
        kotlin.test.assertTrue(BlockSequence.isBlocked(root(btn(text = "차단 해제"))))
        kotlin.test.assertTrue(BlockSequence.isBlocked(root(btn(text = "Unblock"))))
        kotlin.test.assertFalse(BlockSequence.isBlocked(root(btn(text = "번호 차단"))))
        kotlin.test.assertFalse(BlockSequence.isBlocked(root(btn(text = "광고 수신차단 해제는 080-000-0000으로 연락"))))
    }
}
