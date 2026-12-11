package dev.eve.assistant.access

import eve.core.routine.UiNode
import eve.core.routine.flatten

/** 화면이 바뀌었는지 비교하기 위한 값. */
internal fun screenSignature(root: UiNode): Int =
    root.flatten().joinToString("|") { "${it.text}/${it.contentDesc}/${it.viewId}" }.hashCode()
