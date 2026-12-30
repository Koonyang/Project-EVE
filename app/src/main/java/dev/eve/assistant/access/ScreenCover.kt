package dev.eve.assistant.access

import dev.eve.assistant.card.VilleCards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 화면을 덮고 있는 빌레 창. 안드로이드는 앞 창에 가려 만질 수 없는 앱을 접근성에 알려 주지 않는다([android.accessibilityservice.AccessibilityService.getWindows]).
 * 뒤가 비쳐 보여도 마찬가지라, 뒤 화면을 읽는 동안만 창을 치웠다가 되돌린다.
 */
object ScreenCover {
    interface Cover {
        fun hide()
        fun show()
    }

    @Volatile var cover: Cover? = null

    /** @param pixels 그림까지 필요하면 true. 창이 사라지는 움직임이 끝나기를 기다린다. */
    suspend fun <T> aside(svc: EveAccessibilityService, pixels: Boolean, read: suspend (Pair<Snapshot, String>?) -> T): T =
        if (pixels) VilleCards.held { uncovered(svc, pixels, read) } else uncovered(svc, pixels, read)

    private suspend fun <T> uncovered(svc: EveAccessibilityService, pixels: Boolean, read: suspend (Pair<Snapshot, String>?) -> T): T {
        val c = cover
        if (c == null) return read(svc.foregroundSnapshot())
        if (!pixels) svc.foregroundSnapshot()?.let { return read(it) }
        try {
            withContext(Dispatchers.Main) { c.hide() }
            var tries = 0
            while (svc.foregroundSnapshot() == null && tries++ < TRIES) delay(STEP_MS)
            if (pixels) delay(FADE_MS)
            return read(svc.foregroundSnapshot())
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { c.show() }
        }
    }

    private const val TRIES = 20
    private const val STEP_MS = 100L
    private const val FADE_MS = 400L
}
