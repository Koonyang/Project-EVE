package eve.core.routine

/** 접근성 노드 트리의 순수 스냅샷. 참조 동일성으로 식별하므로 data class가 아니다. */
class UiNode(
    val text: String?,
    val contentDesc: String?,
    val viewId: String?,
    val className: String?,
    val clickable: Boolean,
    val scrollable: Boolean,
    val isPassword: Boolean,
    /** left, top, right, bottom */
    val bounds: IntArray,
    val children: List<UiNode> = emptyList(),
    /** 글자 입력 가능한 칸(EditText가 아니어도). */
    val editable: Boolean = false,
)

private val spaces = Regex("\\s+")

fun normText(s: String?): String? = s?.trim()?.replace(spaces, " ")?.takeIf { it.isNotEmpty() }

/** 전위 순회 순서. */
fun UiNode.flatten(): List<UiNode> {
    val out = ArrayList<UiNode>()
    fun walk(n: UiNode) { out += n; n.children.forEach(::walk) }
    walk(this)
    return out
}

private fun matches(n: UiNode, level: MatchLevel, text: String?, desc: String?, id: String?): Boolean = when (level) {
    MatchLevel.ID_TEXT -> id != null && text != null && n.viewId == id && normText(n.text) == text
    MatchLevel.TEXT -> text != null && normText(n.text) == text
    MatchLevel.DESC -> desc != null && normText(n.contentDesc) == desc
    MatchLevel.ID -> id != null && n.viewId == id
}

private fun hasIdentity(n: UiNode) = normText(n.text) != null || normText(n.contentDesc) != null || n.viewId != null

/** 녹화: 누른 노드로부터 단계를 만든다. 비밀번호 칸이거나 식별 정보가 없으면 null. */
fun stepFor(root: UiNode, clicked: UiNode): RoutineStep? {
    if (clicked.isPassword) return null
    val node = if (hasIdentity(clicked)) clicked
    else clicked.flatten().drop(1).firstOrNull { normText(it.text) != null || normText(it.contentDesc) != null } ?: return null
    if (node.isPassword) return null
    val text = normText(node.text)
    val desc = normText(node.contentDesc)
    val id = node.viewId
    val all = root.flatten()
    for (level in MatchLevel.entries) {
        if (!matches(node, level, text, desc, id)) continue
        val candidates = all.filter { matches(it, level, text, desc, id) }
        val idx = candidates.indexOfFirst { it === node }.coerceAtLeast(0)
        return RoutineStep(text, desc, id, node.className, level, idx)
    }
    return null
}

/**
 * 재생: 저장된 단계(level)로 찾는다. fallback이면 낮은 단계로 내려가며 첫 후보를 쓰되,
 * 글자/설명이 있는 단계는 id만 같은 노드(목록의 다른 항목일 수 있음)로는 절대 대체하지 않는다.
 */
fun findNode(root: UiNode, step: RoutineStep, fallback: Boolean = false): UiNode? {
    val all = root.flatten()
    val text = normText(step.text)
    val desc = normText(step.contentDesc)
    val primary = all.filter { matches(it, step.level, text, desc, step.viewId) }
    if (primary.isNotEmpty()) return primary.getOrNull(step.occurrence) ?: primary.first()
    if (!fallback) return null
    val labeled = text != null || desc != null
    for (level in MatchLevel.entries.drop(step.level.ordinal + 1)) {
        if (level == MatchLevel.ID && labeled) continue
        all.firstOrNull { matches(it, level, text, desc, step.viewId) }?.let { return it }
    }
    return null
}

/** node가 클릭 가능하면 node, 아니면 가장 가까운 클릭 가능한 조상. */
fun clickTarget(root: UiNode, node: UiNode): UiNode? {
    fun path(cur: UiNode): List<UiNode>? {
        if (cur === node) return listOf(cur)
        for (c in cur.children) path(c)?.let { return listOf(cur) + it }
        return null
    }
    return path(root)?.lastOrNull { it.clickable }
}

sealed interface StepResolution {
    data class Found(val index: Int, val node: UiNode) : StepResolution
    data class Skipped(val nextIndex: Int, val node: UiNode) : StepResolution
    data object Missing : StepResolution
}

/** 가끔만 뜨는 화면(광고·공지) 대응: 이번 단계가 없고 다음 단계가 보이면 건너뛴다. */
fun resolveStep(root: UiNode, steps: List<RoutineStep>, index: Int, fallback: Boolean = false): StepResolution {
    findNode(root, steps[index], fallback)?.let { return StepResolution.Found(index, it) }
    val next = steps.getOrNull(index + 1) ?: return StepResolution.Missing
    return findNode(root, next, fallback)?.let { StepResolution.Skipped(index + 1, it) } ?: StepResolution.Missing
}
