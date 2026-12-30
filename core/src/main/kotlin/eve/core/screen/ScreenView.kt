package eve.core.screen

import eve.core.routine.UiNode
import eve.core.routine.normText

enum class ItemKind(val word: String) { BUTTON("버튼"), INPUT("입력칸"), SCROLL("스크롤"), TEXT("글자") }

/** AI에게 보여 줄 화면 항목 하나. cx, cy는 0~1000 정규화 중심점. */
class ScreenItem(
    val index: Int,
    val label: String,
    val kind: ItemKind,
    val password: Boolean,
    val cx: Int,
    val cy: Int,
    val node: UiNode,
    /** 자르지 않은 글자. 위험 버튼 판정용. */
    val fullLabel: String = label,
)

class ScreenView(val items: List<ScreenItem>, val text: String, val needsImage: Boolean) {
    fun item(i: Int): ScreenItem? = items.firstOrNull { it.index == i }

    /** [before]에 있던 글자가 절반 이상 남아 있으면 같은 화면으로 본다. */
    fun sameScreenAs(before: ScreenView): Boolean {
        val old = before.items.map { it.fullLabel }.filter { it.isNotBlank() }.toSet()
        val now = items.map { it.fullLabel }.toSet()
        return old.isNotEmpty() && old.count { it in now } * 2 >= old.size
    }

    /** [before] 화면의 [target]을 이 화면에서 다시 찾는다. 글자가 없거나 겹쳐서 확실하지 않으면 null. */
    fun find(target: ScreenItem, before: ScreenView): ScreenItem? {
        fun ScreenView.matches() = items.filter { it.kind == target.kind && it.fullLabel == target.fullLabel }
        if (target.fullLabel.isBlank() || before.matches().size != 1) return null
        return matches().singleOrNull()
    }
}

private const val MAX_LABEL = 60
private const val MIN_TEXT_BUTTONS = 3
private const val PASSWORD_LABEL = "(비밀번호 칸)"

private fun UiNode.visible() = bounds[2] > bounds[0] && bounds[3] > bounds[1]

private fun UiNode.ownText(): List<String> = listOfNotNull(normText(text), normText(contentDesc)).distinct()

/** 클릭 가능한 노드의 글자: 자기 글자 + 클릭 불가 후손 글자(클릭 가능한 후손에서 멈춤). 비밀번호 칸은 내용 대신 표시만. 자르지 않음. */
private fun mergedLabel(n: UiNode): String {
    val parts = ArrayList<String>()
    fun walk(x: UiNode) {
        if (x.isPassword) { parts += PASSWORD_LABEL; return }
        parts += x.ownText()
        x.children.filter { it.visible() && !it.clickable }.forEach(::walk)
    }
    walk(n)
    return parts.distinct().joinToString(" ")
}

/** 접근성 트리를 번호 붙은 목록으로. 비밀번호 칸 내용은 넣지 않는다. */
fun describeScreen(root: UiNode, appLabel: String, width: Int, height: Int): ScreenView {
    val items = ArrayList<ScreenItem>()
    fun add(n: UiNode, full: String, kind: ItemKind) {
        val label = full.take(MAX_LABEL)
        val cx = ((n.bounds[0] + n.bounds[2]) / 2L * 1000 / width.coerceAtLeast(1)).toInt().coerceIn(0, 1000)
        val cy = ((n.bounds[1] + n.bounds[3]) / 2L * 1000 / height.coerceAtLeast(1)).toInt().coerceIn(0, 1000)
        items += ScreenItem(items.size + 1, label, kind, n.isPassword, cx, cy, n, full)
    }
    fun walk(n: UiNode, underClickable: Boolean) {
        if (!n.visible()) return
        when {
            n.clickable -> {
                val input = n.editable || n.className?.contains("EditText") == true
                val label = if (n.isPassword) PASSWORD_LABEL else mergedLabel(n)
                add(n, label, if (input) ItemKind.INPUT else ItemKind.BUTTON)
            }
            n.editable -> add(n, if (n.isPassword) PASSWORD_LABEL else n.ownText().joinToString(" "), ItemKind.INPUT)
            n.scrollable -> add(n, "스크롤 영역", ItemKind.SCROLL)
            !underClickable && n.ownText().isNotEmpty() ->
                add(n, if (n.isPassword) PASSWORD_LABEL else n.ownText().joinToString(" "), ItemKind.TEXT)
        }
        n.children.forEach { walk(it, underClickable || n.clickable) }
    }
    walk(root, false)
    val text = buildString {
        append("앱: ").append(appLabel)
        for (it in items) {
            append("\n[").append(it.index).append("] ").append(it.label.ifEmpty { "(글자 없음)" })
                .append(" (").append(it.kind.word).append(") @").append(it.cx).append(',').append(it.cy)
        }
    }
    val textButtons = items.count { (it.kind == ItemKind.BUTTON || it.kind == ItemKind.INPUT) && it.label.isNotBlank() }
    return ScreenView(items, text, textButtons < MIN_TEXT_BUTTONS)
}
