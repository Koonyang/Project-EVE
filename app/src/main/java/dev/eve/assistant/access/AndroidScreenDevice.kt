package dev.eve.assistant.access

import eve.core.screen.ScreenAction
import eve.core.screen.ScreenCapture
import eve.core.screen.ScreenDevice
import eve.core.screen.ScreenItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 접근성 서비스로 화면을 읽고 누르는 ScreenDevice. */
class AndroidScreenDevice(
    private val svc: EveAccessibilityService,
    private val appLabel: (String) -> String,
) : ScreenDevice {
    private companion object {
        const val POLL_MS = 500L
        const val CHANGE_POLLS = 6
    }

    private var last: Snapshot? = null

    override suspend fun capture(): ScreenCapture? = withContext(Dispatchers.Default) {
        val (snap, pkg) = svc.foregroundSnapshot() ?: return@withContext null
        last = snap
        val (w, h) = svc.screenSize()
        ScreenCapture(snap.root, appLabel(pkg), w, h)
    }

    override suspend fun screenshotJpegBase64(): String? = svc.screenshotJpegBase64()

    override suspend fun perform(action: ScreenAction, item: ScreenItem?): Boolean {
        val snap = last ?: return false
        if (action is ScreenAction.Wait) {
            delay(action.seconds * 1000L)
            return true
        }
        val before = screenSignature(snap.root)
        val ok = withContext(Dispatchers.Default) {
            when (action) {
                is ScreenAction.Tap -> svc.click(snap, item!!.node)
                is ScreenAction.TapXY -> svc.tapAt(action.x, action.y)
                is ScreenAction.TypeText -> svc.setText(snap, item!!.node, action.text)
                is ScreenAction.Scroll -> svc.scroll(snap, item?.node, action.up)
                ScreenAction.Back -> svc.back()
                else -> false
            }
        }
        if (!ok) return false
        if (!waitForChange(before) && action is ScreenAction.Tap) {
            // 접근성 클릭을 무시하는 앱 → 실제 터치로 한 번 더
            if (svc.tap(snap, item!!.node)) waitForChange(before)
        }
        return true
    }

    private suspend fun waitForChange(before: Int): Boolean {
        repeat(CHANGE_POLLS) {
            delay(POLL_MS)
            val now = withContext(Dispatchers.Default) { svc.foregroundSnapshot() } ?: return@repeat
            if (screenSignature(now.first.root) != before) return true
        }
        return false
    }
}
