package eve.core.screen

import eve.core.routine.UiNode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ScreenViewTest {
    private fun n(
        text: String? = null, desc: String? = null, clickable: Boolean = false, scrollable: Boolean = false,
        password: Boolean = false, cls: String = "android.widget.TextView",
        bounds: IntArray = intArrayOf(0, 0, 100, 100), children: List<UiNode> = emptyList(),
    ) = UiNode(text, desc, null, cls, clickable, scrollable, password, bounds, children)

    private fun root(vararg c: UiNode) = n(cls = "FrameLayout", bounds = intArrayOf(0, 0, 1000, 1000), children = c.toList())
    private fun view(r: UiNode) = describeScreen(r, "테스트앱", 1000, 1000)

    @Test fun textMergesIntoNearestClickable() {
        val b = n(clickable = true, children = listOf(n("이어보기")))
        val a = n("강의", clickable = true, children = listOf(b))
        val v = view(root(a))
        assertEquals(listOf("강의", "이어보기"), v.items.map { it.label })
    }

    @Test fun passwordHidden() {
        val v = view(root(n("1234", clickable = true, password = true, cls = "android.widget.EditText")))
        assertFalse(v.text.contains("1234"))
        assertEquals("(비밀번호 칸)", v.items.single().label)
        assertTrue(v.items.single().password)
    }

    @Test fun zeroSizeExcluded() {
        val v = view(root(n("숨김", clickable = true, bounds = intArrayOf(0, 0, 0, 0)), n("보임", clickable = true)))
        assertEquals(listOf("보임"), v.items.map { it.label })
    }

    @Test fun coordsNormalized() {
        val r = n(cls = "FrameLayout", bounds = intArrayOf(0, 0, 1080, 2400),
            children = listOf(n("a", clickable = true, bounds = intArrayOf(0, 0, 540, 1200))))
        val item = describeScreen(r, "앱", 1080, 2400).items.single()
        assertEquals(250, item.cx)
        assertEquals(250, item.cy)
    }

    @Test fun editTextIsInput() =
        assertEquals(ItemKind.INPUT, view(root(n("검색", clickable = true, cls = "android.widget.EditText"))).items.single().kind)

    @Test fun orphanTextIsText() =
        assertEquals(ItemKind.TEXT, view(root(n("진도율 40%"))).items.single().kind)

    @Test fun scrollableListed() {
        val item = view(root(n(scrollable = true, cls = "RecyclerView"))).items.single()
        assertEquals(ItemKind.SCROLL, item.kind)
        assertEquals("스크롤 영역", item.label)
    }

    @Test fun needsImageBelowThree() {
        assertTrue(view(root(n("a", clickable = true), n("b", clickable = true))).needsImage)
        assertFalse(view(root(n("a", clickable = true), n("b", clickable = true), n("c", clickable = true))).needsImage)
    }

    @Test fun formatLine() {
        val v = view(root(n("출석체크", clickable = true, bounds = intArrayOf(400, 400, 600, 600))))
        assertEquals("앱: 테스트앱", v.text.lines()[0])
        assertEquals("[1] 출석체크 (버튼) @500,500", v.text.lines()[1])
        assertEquals("출석체크", v.item(1)?.label)
    }
}

class ScreenViewReviewTest {
    private fun n(text: String? = null, clickable: Boolean = false, password: Boolean = false, children: List<UiNode> = emptyList()) =
        UiNode(text, null, null, "android.widget.TextView", clickable, false, password, intArrayOf(0, 0, 100, 100), children)

    private fun root(vararg c: UiNode) = UiNode(null, null, null, "Frame", false, false, false, intArrayOf(0, 0, 1000, 1000), c.toList())

    @Test fun passwordDescendantNotMerged() {
        val v = describeScreen(root(n(clickable = true, children = listOf(n("비번"), n("secret99", password = true)))), "앱", 1000, 1000)
        assertFalse(v.text.contains("secret99"))
        assertFalse(v.items.single().fullLabel.contains("secret99"))
    }

    @Test fun fullLabelNotTruncated() {
        val long = "가".repeat(70)
        val item = describeScreen(root(n(clickable = true, children = listOf(n(long), n("바로 구매")))), "앱", 1000, 1000).items.single()
        assertTrue(item.label.length <= 60)
        assertTrue(item.fullLabel.endsWith("바로 구매"))
    }
}

class ScreenViewEditableTest {
    private fun root(vararg c: UiNode) = UiNode(null, null, null, "Frame", false, false, false, intArrayOf(0, 0, 1000, 1000), c.toList())

    @Test fun editableNonEditTextIsInput() {
        val field = UiNode("검색어", null, null, "android.view.View", false, false, false, intArrayOf(0, 0, 10, 10), editable = true)
        val item = describeScreen(root(field), "앱", 1000, 1000).items.single()
        assertEquals(ItemKind.INPUT, item.kind)
    }

    @Test fun editableInsideClickableStillListed() {
        val field = UiNode(null, null, null, "android.view.View", false, false, false, intArrayOf(0, 0, 10, 10), editable = true)
        val box = UiNode("검색", null, null, "Layout", true, false, false, intArrayOf(0, 0, 20, 20), listOf(field))
        val kinds = describeScreen(root(box), "앱", 1000, 1000).items.map { it.kind }
        assertEquals(listOf(ItemKind.BUTTON, ItemKind.INPUT), kinds)
    }
}
