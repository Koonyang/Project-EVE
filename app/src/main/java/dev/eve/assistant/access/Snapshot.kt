package dev.eve.assistant.access

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import eve.core.routine.UiNode
import java.util.IdentityHashMap

/** 접근성 노드 트리를 순수 UiNode로 옮긴 것. 클릭하려면 infos로 원래 노드를 찾는다. */
class Snapshot(val root: UiNode, val infos: Map<UiNode, AccessibilityNodeInfo>) {
    fun nodeFor(info: AccessibilityNodeInfo): UiNode? = infos.entries.firstOrNull { it.value == info }?.key
}

private const val MAX_DEPTH = 60

fun snapshotOf(rootInfo: AccessibilityNodeInfo): Snapshot {
    val map = IdentityHashMap<UiNode, AccessibilityNodeInfo>()
    fun build(info: AccessibilityNodeInfo, depth: Int): UiNode {
        val kids = if (depth >= MAX_DEPTH) emptyList() else (0 until info.childCount)
            .mapNotNull { info.getChild(it) }
            .filter { it.isVisibleToUser }
            .map { build(it, depth + 1) }
        val r = Rect()
        info.getBoundsInScreen(r)
        val node = UiNode(
            text = info.text?.toString(),
            contentDesc = info.contentDescription?.toString(),
            viewId = info.viewIdResourceName,
            className = info.className?.toString(),
            clickable = info.isClickable,
            scrollable = info.isScrollable,
            isPassword = info.isPassword,
            bounds = intArrayOf(r.left, r.top, r.right, r.bottom),
            children = kids,
            editable = info.isEditable,
            checked = info.isChecked,
        )
        map[node] = info
        return node
    }
    return Snapshot(build(rootInfo, 0), map)
}
