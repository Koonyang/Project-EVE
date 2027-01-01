package dev.eve.assistant.exec

import android.content.Context
import android.graphics.Bitmap
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.access.ScreenCover
import dev.eve.assistant.data.PerkStore
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.perk.BarcodeActivity
import eve.core.Action
import eve.core.QuickReply
import eve.core.aware.ScreenGuard
import eve.core.matchApp
import eve.core.perk.Barcode
import eve.core.perk.BarcodeDesk
import eve.core.perk.BarcodeShow
import eve.core.perk.Barcodes
import eve.core.perk.Perk
import eve.core.perk.PerkDesk
import eve.core.routine.Routine
import eve.core.routine.flatten
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 바코드 띄우기와 화면에서 읽어 저장하기. 번호는 결과 글에 넣지 않는다(AI로 간다). */
class BarcodeHandler(
    private val context: Context,
    private val launcher: Launcher,
    private val settings: SecureSettings,
    private val store: () -> PerkStore,
    private val routines: () -> List<Routine>,
    /** 지금 떠 있는 바에 띄웠으면 true. */
    private val inPlace: suspend (Perk) -> Boolean,
    private val runRoutine: suspend (name: String) -> String,
) {
    suspend fun run(action: Action.Barcodes): String = when (action) {
        is Action.ShowBarcode -> show(action.target)
        is Action.SaveBarcode -> save(action)
        is Action.CompareBarcode -> compare(action.target)
    }

    private suspend fun show(target: String): String {
        val today = LocalDate.now()
        val book = store().book.value ?: return "오류: 혜택 지갑 파일을 열 수 없음"
        return when (val s = BarcodeDesk.show(book, target, today)) {
            is BarcodeShow.No -> s.why
            is BarcodeShow.Code -> open(s.perk) ?: "${PerkDesk.line(s.perk, today)}. 바코드 띄웠어요."
            is BarcodeShow.InApp -> inApp(s.perk)
        }
    }

    /** null이면 성공. */
    private suspend fun open(p: Perk): String? =
        if (inPlace(p)) null else launcher.start(BarcodeActivity.intent(context, p.id), launches = true)?.let { "오류: $it" }

    private suspend fun inApp(p: Perk): String {
        val app = matchApp(p.app ?: p.name, launcher.apps())
        BarcodeDesk.routineFor(p, app?.packageName, routines())?.let { return runRoutine(it.name) }
        val i = app?.let { context.packageManager.getLaunchIntentForPackage(it.packageName) }
            ?: return "오류: 번호가 바뀌는 바코드라 앱에서 봐야 하는데 여는 앱을 모름. 혜택 지갑에서 '여는 앱'을 적거나 바코드 화면까지 가는 루틴을 녹화하면 된다고 알려 줘"
        launcher.start(i, launches = true)?.let { return "오류: $it" }
        return "번호가 바뀌는 바코드라 ${QuickReply.Result.opened(app.label)}. 바코드 화면까지 가는 길을 '${p.name} 바코드' 루틴으로 한 번 녹화해 두면 다음부터 거기까지 열어 줄게요."
    }

    private suspend fun compare(target: String): String {
        val seen = look()
        seen.why?.let { return it }
        val book = store().book.value ?: return "오류: 혜택 지갑 파일을 열 수 없음"
        return BarcodeDesk.compare(book, target, seen.codes, seen.countsDown, LocalDate.now())
    }

    /** 지금 앞에 있는 앱 화면의 바코드를 읽는다. */
    private suspend fun look(): Seen {
        val svc = EveAccessibilityService.instance ?: return Seen(why = "오류: 접근성이 꺼져 있어 화면을 못 봄. 설정에서 켜거나, 스크린샷을 찍어 빌레로 공유하면 된다고 알려 줘")
        return ScreenCover.aside(svc, pixels = true) { front ->
            val (snap, pkg) = front ?: return@aside Seen(why = "오류: 앞에 떠 있는 앱 화면을 찾지 못함. $SHARE")
            if (ScreenGuard.skip(snap.root, pkg, settings.awareExcludedApps, onDemand = true)) return@aside Seen(why = "오류: 보호된 화면이라 읽지 않음. $SHARE")
            val texts = snap.root.flatten().flatMap { listOfNotNull(it.text, it.contentDesc) }
            // 막 뜬 화면이거나 바코드가 늦게 그려질 수 있어 한 번 더 본다. 스크린샷은 1초에 한 번만 찍힌다.
            val codes = read(svc).ifEmpty { delay(AGAIN_MS); read(svc) }
            Seen(codes, pkg, BarcodeDesk.countsDown(texts))
        }
    }

    private suspend fun save(a: Action.SaveBarcode): String {
        val seen = look()
        seen.why?.let { return it }
        val code = seen.codes.firstOrNull() ?: return "오류: 화면에서 바코드를 못 찾음. 바코드가 전부 보이게 한 뒤 다시 말하게 해. 캡처가 막힌 앱이면 혜택 지갑에서 번호를 직접 적으면 된다고 알려 줘"
        val pm = context.packageManager
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(seen.pkg, 0)).toString() }.getOrNull()
        val perk = withContext(Dispatchers.IO) { store().addCode(a.name, a.kind, code, seen.countsDown, label) }
        if (perk.changing) return "${perk.name} 바코드를 저장했어요. 그런데 ${BarcodeText.CHANGING}"
        return open(perk)?.let { "${perk.name} 바코드를 저장했어요. 띄우지는 못했어요." } ?: "${perk.name} 바코드를 저장했어요. 띄운 화면의 번호가 맞는지 봐 주세요."
    }

    private class Seen(val codes: List<Barcode> = emptyList(), val pkg: String = "", val countsDown: Boolean = false, val why: String? = null)

    private suspend fun read(svc: EveAccessibilityService): List<Barcode> {
        val shot = svc.screenshot() ?: return emptyList()
        return withContext(Dispatchers.Default) { shot.readBarcodes().also { shot.recycle() } }
    }

    private companion object {
        const val AGAIN_MS = 1_100L
        const val SHARE = "스크린샷을 찍어 빌레로 공유하면 된다고 알려 줘"
    }
}

object BarcodeText {
    const val CHANGING = "번호가 바뀌는 바코드 같아요. 띄워 달라고 하면 앱의 바코드 화면을 열게요. 거기까지 가는 길을 루틴으로 한 번 녹화해 두면 돼요."
}

/** 폰 안에서만 읽는다. */
fun Bitmap.readBarcode(): Barcode? = readBarcodes().firstOrNull()

private fun Bitmap.readBarcodes(): List<Barcode> {
    val px = IntArray(width * height)
    getPixels(px, 0, width, 0, 0, width, height)
    return Barcodes.readAll(px, width, height)
}
