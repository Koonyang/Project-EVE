package dev.eve.assistant.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.annotation.RequiresApi
import dev.eve.assistant.MainActivity
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleCards
import eve.core.routine.MatchLevel
import eve.core.routine.RoutineStep
import eve.core.routine.UiNode
import eve.core.routine.clickTarget
import eve.core.routine.stepAt
import eve.core.routine.swipeStep
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** 루틴 녹화·재생, AI 화면 조작용. 녹화는 이벤트가 아니라 투명 막(TouchRecorder)으로 받는다. */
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
    private var touch: TouchRecorder? = null

    private var watcher: dev.eve.assistant.aware.ScreenWatcher? = null
    private var adSkipper: dev.eve.assistant.aware.AdSkipper? = null
    private var doze: dev.eve.assistant.doze.DozeWatch? = null
    private var silver: dev.eve.assistant.game.SilverWatch? = null

    override fun onServiceConnected() {
        instance = this
        watcher = dev.eve.assistant.aware.ScreenWatcher(this)
        adSkipper = dev.eve.assistant.aware.AdSkipper(this)
        silver = dev.eve.assistant.game.SilverWatch(this)
        VilleCards.attach(this)
        doze = dev.eve.assistant.doze.DozeWatch(this)
        (applicationContext as EveApp).brief.attach(this)
        (applicationContext as EveApp).routineTimer.attach(this)
    }

    override fun onDestroy() {
        finishRecording(save = false)
        watcher?.stop(); watcher = null
        adSkipper?.stop(); adSkipper = null
        silver?.stop(); silver = null
        doze?.stop(); doze = null
        VilleCards.detach(this)
        (applicationContext as EveApp).brief.detach(this)
        (applicationContext as EveApp).routineTimer.detach(this)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (recordPkg != null) return
        val t = event.eventType
        if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            watcher?.onChange()
            adSkipper?.onChange(event.packageName)
        }
        if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) silver?.onWindow(event.packageName)
    }

    /**
     * 녹화: 투명 막이 받은 손가락 위치로 단계를 만든다(클릭 신호를 안 보내는 앱도 잡힘).
     * 터치를 앱에 넘기기 전에 불리므로 누르기 직전 화면 기준이다. 키보드 위 터치는 녹화하지 않는다.
     */
    private fun onKeyboard(x: Int, y: Int): Boolean {
        val r = Rect()
        return windows.any { w ->
            w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && r.also { w.getBoundsInScreen(it) }.contains(x, y)
        }
    }

    /** 녹화: 스크롤도 단계로 남긴다(스크롤해야 보이는 버튼이 재생 때 화면 밖에 있지 않도록). 키보드 위 쓸기는 제외. */
    private fun recordSwipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        if (recordPkg == null || onKeyboard(x1, y1)) return
        val (w, h) = screenSize()
        steps += swipeStep(x1, y1, x2, y2, ms, w, h)
        overlay?.setCount(steps.size)
    }

    private fun recordTap(x: Int, y: Int) {
        if (recordPkg == null) return
        if (onKeyboard(x, y)) return
        val (w, h) = screenSize()
        val fg = foregroundSnapshot()
        val step = if (fg == null) RoutineStep(level = MatchLevel.POINT, x = (x * 1000L / w).toInt(), y = (y * 1000L / h).toInt())
        else stepAt(fg.first.root, x, y, w, h)?.copy(pkg = fg.second.takeIf { it != recordPkg })
        if (step == null) {
            Toast.makeText(this, "비밀번호 칸은 녹화 안 해요", Toast.LENGTH_SHORT).show()
            return
        }
        steps += step
        overlay?.setCount(steps.size)
    }

    /** 앱을 처음 화면부터 열고 녹화 시작. 완료면 단계 목록, 취소면 null. */
    fun startRecording(packageName: String, onFinish: (List<RoutineStep>?) -> Unit): Boolean {
        finishRecording(save = false)
        if (!launchFresh(this, packageName)) return false
        steps.clear()
        this.onFinish = onFinish
        recordPkg = packageName
        VilleCards.hold()
        touch = TouchRecorder(this, ::recordTap, ::recordSwipe).also { it.show() }
        overlay = RecordOverlay(this, onDone = { finishRecording(save = true) }, onCancel = { finishRecording(save = false) })
            .also { it.show() }
        return true
    }

    private fun finishRecording(save: Boolean) {
        if (recordPkg == null) return
        recordPkg = null
        VilleCards.release()
        touch?.hide()
        touch = null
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

    /** 녹화한 쓸어 넘기기를 그대로 다시 한다(0~1000 비율 좌표). 끝날 때까지 기다린다. */
    suspend fun swipeAt(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): Boolean {
        val (w, h) = screenSize()
        val path = Path().apply { moveTo(x1 * w / 1000f, y1 * h / 1000f); lineTo(x2 * w / 1000f, y2 * h / 1000f) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms.coerceIn(1L, 10_000L))).build()
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val cb = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                    override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resume(false) }
                }
                if (!dispatchGesture(g, cb, null) && cont.isActive) cont.resume(false)
            }
        }
    }

    // ---- 알림 읽기: 번호 차단 ----

    /**
     * 열린 문자 대화에서 BlockSequence 순서대로 누른다. AI를 쓰지 않고, 화면 글자를 남기지 않는다.
     * 단계마다 최대 3초 기다리며, 하나라도 못 찾으면 false.
     */
    suspend fun runBlock(pkg: String): Boolean = VilleCards.held { blockSteps(pkg) }

    private suspend fun blockSteps(pkg: String): Boolean {
        val seq = eve.core.aware.BlockSequence
        // 묶음 알림이 대화 목록을 열었으면 누르지 않는다.
        if (!waitFor(pkg) { seq.isConversation(it.root) }) return false
        for (step in 0 until seq.STEPS) {
            var done = false
            val until = System.currentTimeMillis() + 3_000
            while (!done && System.currentTimeMillis() < until) {
                kotlinx.coroutines.delay(300)
                val snap = currentSnapshot(pkg) ?: continue
                if (step == seq.STEPS - 1) {
                    // 사용자가 동의하지 않은 스팸 신고는 끄고 확인한다.
                    val report = seq.reportToggle(snap.root)
                    if (report != null) { click(snap, report); continue }
                }
                val target = seq.target(snap.root, step) ?: continue
                done = click(snap, target)
            }
            if (!done) return step == seq.STEPS - 1 && verifyBlocked(pkg)
        }
        return true
    }

    /** 확인 창 없이 바로 차단되는 앱: 메뉴를 다시 열어 "차단 해제"가 보이면 성공. */
    private suspend fun verifyBlocked(pkg: String): Boolean {
        val seq = eve.core.aware.BlockSequence
        val snap = currentSnapshot(pkg) ?: return false
        val more = seq.target(snap.root, 0) ?: return false
        if (!click(snap, more)) return false
        val blocked = waitFor(pkg) { seq.isBlocked(it.root) }
        performGlobalAction(GLOBAL_ACTION_BACK)
        return blocked
    }

    private suspend fun waitFor(pkg: String, ms: Long = 3_000, ok: (Snapshot) -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            kotlinx.coroutines.delay(300)
            val snap = currentSnapshot(pkg) ?: continue
            if (ok(snap)) return true
        }
        return false
    }

    // ---- AI 화면 조작용 ----

    /** 앞에 떠 있는 다른 앱 창(빌레·시스템 UI 제외)의 스냅샷과 패키지명. */
    fun foregroundSnapshot(): Pair<Snapshot, String>? {
        fun ok(pkg: String?) = pkg != null && pkg != packageName && pkg != "com.android.systemui"
        val active = rootInActiveWindow?.takeIf { ok(it.packageName?.toString()) }
        val root = active ?: windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }
            .firstOrNull { ok(it.packageName?.toString()) }
            ?: return null
        return snapshotOf(root) to root.packageName.toString()
    }

    /** 실제 화면 크기(접근성 좌표와 같은 기준). */
    @Suppress("DEPRECATION")
    fun screenSize(): Pair<Int, Int> {
        val m = DisplayMetrics()
        getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    /** 줄이지 않은 화면 그림(바코드 읽기용). 안드로이드 11 미만이거나 실패하면 null. */
    suspend fun screenshot(): Bitmap? = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) null else screenshotR()

    /** 스크린샷을 긴 변 1024px JPEG base64로. 안드로이드 11 미만이거나 실패(보안 화면 등)면 null. */
    suspend fun screenshotJpegBase64(): String? =
        screenshot()?.let { full -> withContext(Dispatchers.Default) { full.shrunkJpeg() } }

    private fun Bitmap.shrunkJpeg(): String {
        val scale = 1024f / maxOf(width, height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(this, (width * scale).toInt(), (height * scale).toInt(), true).also { recycle() } else this
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 70, out)
        small.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun screenshotR(): Bitmap? {
        val shot = suspendCancellableCoroutine<AccessibilityService.ScreenshotResult?> { cont ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    if (cont.isActive) cont.resume(result) else result.hardwareBuffer.close() // 취소됐으면 버퍼 바로 반납
                }
                override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
            })
        } ?: return null
        return withContext(Dispatchers.Default) {
            val buffer = shot.hardwareBuffer
            try {
                val hw = Bitmap.wrapHardwareBuffer(buffer, shot.colorSpace) ?: return@withContext null
                hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() }
            } finally {
                buffer.close()
            }
        }
    }

    private fun gesture(path: Path, ms: Long): Boolean =
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), null, null)

    /** 0~1000 정규화 좌표를 실제 터치로 탭. */
    fun tapAt(xNorm: Int, yNorm: Int): Boolean {
        val (w, h) = screenSize()
        return gesture(Path().apply { moveTo(xNorm * w / 1000f, yNorm * h / 1000f) }, 50)
    }

    /** 입력칸에 글자 넣기. 비밀번호 칸은 거부. */
    fun setText(snap: Snapshot, node: UiNode, text: String): Boolean {
        if (node.isPassword) return false
        val info = snap.infos[node] ?: return false
        if (!info.refresh() || info.isPassword) return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return info.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** node(없으면 가장 넓은 스크롤 영역)를 스크롤. 스크롤 영역이 없으면 화면 가운데를 쓸어 넘긴다(게임 등). */
    fun scroll(snap: Snapshot, node: UiNode?, up: Boolean): Boolean {
        val target = node?.takeIf { it.scrollable } ?: snap.infos.keys.filter { it.scrollable }
            .maxByOrNull { (it.bounds[2] - it.bounds[0]).toLong() * (it.bounds[3] - it.bounds[1]) }
        val info = target?.let { snap.infos[it] }
        if (info != null && info.refresh()) {
            val act = if (up) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            if (info.performAction(act)) return true
        }
        val (w, h) = screenSize()
        val (from, to) = if (up) h * 0.3f to h * 0.7f else h * 0.7f to h * 0.3f
        return gesture(Path().apply { moveTo(w / 2f, from); lineTo(w / 2f, to) }, 300)
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
}
