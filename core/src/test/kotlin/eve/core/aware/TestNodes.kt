package eve.core.aware

import eve.core.routine.UiNode

internal fun node(
    text: String? = null, contentDesc: String? = null, viewId: String? = null,
    isPassword: Boolean = false, clickable: Boolean = false, bottom: Int = 100, checked: Boolean = false, editable: Boolean = false,
    children: List<UiNode> = emptyList(),
) = UiNode(text, contentDesc, viewId, "android.view.View", clickable, false, isPassword, intArrayOf(0, bottom - 50, 100, bottom), children, editable = editable, checked = checked)

internal fun btn(text: String? = null, desc: String? = null, bottom: Int = 100) = node(text = text, contentDesc = desc, clickable = true, bottom = bottom)

internal fun root(vararg kids: UiNode) = node(children = kids.toList(), bottom = 2000)
