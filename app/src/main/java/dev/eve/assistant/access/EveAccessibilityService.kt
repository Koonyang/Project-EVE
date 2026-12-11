package dev.eve.assistant.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import dev.eve.assistant.MainActivity
import eve.core.routine.RoutineStep
import eve.core.routine.UiNode
import eve.core.routine.clickTarget
import eve.core.routine.stepFor

/** 루틴 녹화·재생 전용. 녹화 중이 아닐 때는 이벤트를 바로 버린다. */
class EveAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: EveAccessibilityService? = null
            private set

        fun isEnabled(ctx: Context): Boolean {
            val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(ctx, EveAccessibilityService::class.java)
            return list.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        fun launchFresh(ctx: Context, packageName: String): Boolean {
            val i = ctx.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            return true
        }
    }

    @Volatile private var recordPkg: String? = null
    private val steps = mutableListOf<RoutineStep>()
    private var onFinish: ((List<RoutineStep>?) -> Unit)? = null
    private var overlay: RecordOverlay? = null

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        finishRecording(save = false)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = recordPkg ?: return
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED || event.packageName?.toString() != pkg) return
        val src = event.source ?: return
        if (src.isPassword) {
            Toast.makeText(this, "비밀번호 칸은 녹화 안 해요", Toast.LENGTH_SHORT).show()
            return
        }
        val rootInfo = src.window?.root ?: rootInActiveWindow
        val snap = rootInfo?.let(::snapshotOf)
        val node = snap?.nodeFor(src)
        val step = (if (snap != null && node != null) stepFor(snap.root, node)
        else snapshotOf(src).let { stepFor(it.root, it.root) })
            ?: stepFromEvent(event, src)
        if (step == null) return
        steps += step
        overlay?.setCount(steps.size)
    }

    /**
     * 클릭 직후 화면이 바뀌면 source의 자식이 이미 사라져 글자를 못 얻는다(뒤로가기처럼 자기 자신에 글자가 있는 건 괜찮음).
     * 이벤트가 클릭 시점에 담아 온 글자로 단계를 만든다.
     */
    private fun stepFromEvent(event: AccessibilityEvent, src: AccessibilityNodeInfo): RoutineStep? {
        val text = event.text.firstNotNullOfOrNull { eve.core.routine.normText(it?.toString()) }
        val desc = eve.core.routine.normText(event.contentDescription?.toString())
        if (text == null && desc == null) return null
        val level = if (text != null) eve.core.routine.MatchLevel.TEXT else eve.core.routine.MatchLevel.DESC
        return RoutineStep(text, desc.takeIf { text == null }, src.viewIdResourceName, src.className?.toString(), level, 0)
    }

    /** 앱을 처음 화면부터 열고 녹화 시작. 완료면 단계 목록, 취소면 null. */
    fun startRecording(packageName: String, onFinish: (List<RoutineStep>?) -> Unit): Boolean {
        finishRecording(save = false)
        if (!launchFresh(this, packageName)) return false
        steps.clear()
        this.onFinish = onFinish
        recordPkg = packageName
        overlay = RecordOverlay(this, onDone = { finishRecording(save = true) }, onCancel = { finishRecording(save = false) })
            .also { it.show() }
        return true
    }

    private fun finishRecording(save: Boolean) {
        if (recordPkg == null) return
        recordPkg = null
        overlay?.hide()
        overlay = null
        val cb = onFinish
        onFinish = null
        cb?.invoke(if (save) steps.toList() else null)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
    }

    /** 해당 앱 창의 현재 화면. 그 앱이 화면에 없으면 null. */
    fun currentSnapshot(packageName: String): Snapshot? {
        val root = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }
            .firstOrNull { it.packageName?.toString() == packageName }
            ?: rootInActiveWindow?.takeIf { it.packageName?.toString() == packageName }
            ?: return null
        return snapshotOf(root)
    }

    /**
     * 노드(또는 클릭 가능한 조상)를 누른다. 클릭 가능한 게 없으면 노드 영역 중앙을 탭.
     * 노드가 이미 사라졌으면(refresh 실패) 아무것도 누르지 않고 false.
     */
    fun click(snap: Snapshot, node: UiNode): Boolean {
        val info = clickTarget(snap.root, node)?.let { snap.infos[it] }
        if (info != null) return info.refresh() && info.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return tap(snap, node)
    }

    /** 노드 영역 중앙을 실제 터치로 탭. */
    fun tap(snap: Snapshot, node: UiNode): Boolean {
        val src = snap.infos[node] ?: return false
        if (!src.refresh()) return false
        val r = Rect()
        src.getBoundsInScreen(r)
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 50)).build(), null, null)
    }

    /** 스크롤 가능한 첫 영역을 앞으로 스크롤. 성공하면 true. */
    fun scrollForward(snap: Snapshot): Boolean =
        snap.infos.entries.filter { it.key.scrollable }
            .any { it.value.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
}
