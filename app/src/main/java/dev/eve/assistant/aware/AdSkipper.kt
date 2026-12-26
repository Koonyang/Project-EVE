package dev.eve.assistant.aware

import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import eve.core.aware.AdSkip
import eve.core.aware.AdSkip.Verdict
import eve.core.aware.AdSkipTries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 유튜브 광고에 [건너뛰기]가 뜨면 누른다. 화면 전체가 아니라 그 버튼만 찾는다. */
class AdSkipper(
    private val svc: EveAccessibilityService,
    /** 테스트에서 갈아 끼운다(Robolectric은 노드 검색을 흉내 내지 않는다). */
    private val byText: (AccessibilityNodeInfo, String) -> List<AccessibilityNodeInfo> = { n, q -> n.findAccessibilityNodeInfosByText(q) },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val tries = AdSkipTries()
    private var job: Job? = null
    private var changed = false

    /** 유튜브 화면이 바뀔 때마다(메인). 많이 와도 [GAP_MS]에 한 번만 본다. */
    fun onChange(pkg: CharSequence?) {
        if (pkg?.toString() != AdSkip.PKG || !enabled()) return
        changed = true
        if (job?.isActive == true) return
        job = scope.launch {
            var again = false
            while ((changed || again) && enabled()) {
                changed = false
                again = withContext(Dispatchers.Default) {
                    try { check() } catch (e: RuntimeException) { Log.w("AdSkip", e.javaClass.simpleName); false }
                }
                delay(GAP_MS)
            }
        }
    }

    fun stop() = scope.cancel()

    private fun enabled() = (svc.applicationContext as EveApp).settings.adSkipEnabled

    /** 버튼이 아직 있어 다시 봐야 하면 true. */
    private fun check(): Boolean {
        val root = svc.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == AdSkip.PKG }
        val (button, verdict) = root?.let(::find) ?: run { tries.gone(); return false }
        if (verdict == Verdict.WAIT) return true
        when (tries.next()) {
            AdSkipTries.How.STOP -> return false
            AdSkipTries.How.CLICK -> if (!click(button)) touch(button)
            AdSkipTries.How.TOUCH -> touch(button)
        }
        return true
    }

    private fun find(root: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo, Verdict>? {
        for (id in AdSkip.IDS) root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser }
            ?.let { return it to AdSkip.byId(labels(it)) }
        val ad by lazy {
            AdSkip.AD_QUERIES.any { q -> byText(root, q).any { n -> n.isVisibleToUser && own(n).any(AdSkip::isAdMark) } }
        }
        for (q in AdSkip.QUERIES) byText(root, q)
            .firstOrNull { n -> n.isVisibleToUser && !n.isEditable && own(n).any { AdSkip.byLabel(it) { ad } == Verdict.PRESS } }
            ?.let { return it to Verdict.PRESS }
        return null
    }

    private fun own(n: AccessibilityNodeInfo) = listOf(n.text?.toString(), n.contentDescription?.toString())

    private fun labels(n: AccessibilityNodeInfo, depth: Int = 0): List<String?> = own(n) +
        if (depth >= 3) emptyList() else (0 until n.childCount).mapNotNull { n.getChild(it) }
            .filter { it.isVisibleToUser }.flatMap { labels(it, depth + 1) }

    private fun bounds(n: AccessibilityNodeInfo): IntArray =
        Rect().also { n.getBoundsInScreen(it) }.let { intArrayOf(it.left, it.top, it.right, it.bottom) }

    private fun click(button: AccessibilityNodeInfo): Boolean {
        val inner = bounds(button)
        return generateSequence(button) { it.parent }.take(4)
            .takeWhile { AdSkip.wraps(inner, bounds(it)) }
            .firstOrNull { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun touch(button: AccessibilityNodeInfo) {
        if (!button.refresh() || !button.isVisibleToUser) return
        val (l, t, r, b) = bounds(button)
        val (w, h) = svc.screenSize()
        svc.tapAt((l + r) * 500 / w, (t + b) * 500 / h)
    }

    private companion object { const val GAP_MS = 700L }
}
