package dev.eve.assistant.game

import android.app.KeyguardManager
import android.app.PendingIntent
import android.graphics.Bitmap
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.VilleCards
import eve.core.game.SilverGauge
import eve.core.game.SilverReader
import eve.core.game.SilverSession
import eve.core.game.SilverState
import eve.core.game.SilverText
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** 실버 팰리스 기력·자유 일정표: 마지막으로 본 값을 두고 흐른 시간을 더해 답한다. */
class Silver(private val app: EveApp, private val now: () -> Long = System::currentTimeMillis) {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val _state by lazy { MutableStateFlow(put(emptyMap(), listOfNotNull(
        SilverState.decode(app.settings.silverEnergy), SilverState.decode(app.settings.silverFree, SilverGauge.FREE)))) }
    /** 본 적 있는 것만, [SilverGauge] 차례로. */
    val state: StateFlow<Map<SilverGauge, SilverState>> get() = _state.asStateFlow()
    private val _log = MutableStateFlow<String?>(null)
    /** 마지막으로 화면을 읽은 결과. 안 읽힐 때 까닭을 보려고 메모리에만 둔다. */
    val log: StateFlow<String?> = _log.asStateFlow()

    private var gotOne = false

    private fun put(old: Map<SilverGauge, SilverState>, new: List<SilverState>) = (old + new.associateBy { it.gauge }).toSortedMap()

    fun set(read: Map<SilverGauge, Int>) {
        if (read.isEmpty()) return
        val new = read.map { (g, n) -> SilverState(n, now(), g) }
        _state.value = put(_state.value, new)
        new.forEach { when (it.gauge) { SilverGauge.ENERGY -> app.settings.silverEnergy = it.encode(); SilverGauge.FREE -> app.settings.silverFree = it.encode() } }
    }

    /** 말로 고쳤을 때의 답. */
    fun fix(energy: Int?, free: Int?): String {
        set(listOfNotNull(energy?.let { SilverGauge.ENERGY to it }, free?.let { SilverGauge.FREE to it }).toMap())
        return "실버 팰리스 값을 고침\n" + answer()
    }

    fun answer(): String = SilverText.status(_state.value.values.toList(), now(), zone)

    /** 화면에서 읽은 글자로 값을 고친다. */
    fun read(lines: List<String>): Map<SilverGauge, Int> {
        val read = SilverReader.read(lines)
        set(read)
        if (read.isNotEmpty()) gotOne = true
        if (read.isNotEmpty() || !gotOne) note(describe(lines)) // 게이지는 잠깐만 보이므로 읽은 기록을 "안 보임"으로 덮지 않는다
        return read
    }

    fun note(what: String) { _log.value = LocalTime.now().format(TIME) + " " + what }

    fun openGame(): PendingIntent? = app.settings.silverPackage?.let(app.packageManager::getLaunchIntentForPackage)
        ?.let { PendingIntent.getActivity(app, 2, it, PendingIntent.FLAG_IMMUTABLE) }

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("H:mm")

        fun describe(lines: List<String>): String = SilverReader.read(lines).takeIf { it.isNotEmpty() }?.let { r -> r.entries.joinToString(", ") { (g, n) -> "${g.label} $n/${g.max}" } + " 읽음" }
            ?: SilverReader.fractions(lines).let { f -> if (f.isEmpty()) "화면에 숫자/숫자가 안 보임" else "게이지를 못 가림. 보인 숫자: ${f.take(8).joinToString(", ")}" }
    }
}

/** 폰 안에서만 도는 글자 인식기. 사진을 저장하거나 보내지 않는다. 자주 읽을 때 모델을 거듭 올리지 않게 [close]까지 열어 둔다. 메인에서만 쓴다. */
object ScreenText {
    private var reader: TextRecognizer? = null

    suspend fun lines(image: Bitmap): List<String> {
        val r = reader ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { reader = it }
        return suspendCancellableCoroutine { cont ->
            r.process(InputImage.fromBitmap(image, 0))
                .addOnSuccessListener { t -> if (cont.isActive) cont.resume(t.textBlocks.flatMap { it.lines }.map { it.text }) }
                .addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
        }
    }

    fun close() { reader?.close(); reader = null }
}

/** 실버 팰리스가 앞에 있는 동안만 화면을 찍어 게이지를 읽는다. 게이지는 잠깐만 보여서 자주 찍고, 둘 다 쓴 걸 보면 게임을 다시 열 때까지 쉰다. */
class SilverWatch(
    private val svc: EveAccessibilityService,
    private val silver: Silver = (svc.applicationContext as EveApp).silver,
    private val shoot: suspend () -> Bitmap? = { VilleCards.held { svc.screenshot() } },
    private val read: suspend (Bitmap) -> List<String> = ScreenText::lines,
    private val firstMs: Long = 10_000L,
    private val gapMs: Long = 5_000L,
    private val againMs: Long = 1_000L,
) {
    private val settings = (svc.applicationContext as EveApp).settings
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val games = HashMap<String, Boolean>()
    private var front: String? = null
    private var job: Job? = null

    /** 앞에 뜬 창이 바뀔 때(메인). */
    fun onWindow(pkg: CharSequence?) {
        val p = pkg?.toString() ?: return
        if (!settings.silverWatchEnabled) { end(); return }
        if (p == svc.packageName || p == "com.android.systemui" || p == keyboard()) return // 게임 위에 잠깐 뜨는 것
        if (!isGame(p)) { end(); return }
        if (front == p) return
        end()
        front = p
        if (settings.silverPackage != p) settings.silverPackage = p
        job = scope.launch { watch(p) }
    }

    fun stop() { end(); scope.cancel() }

    private fun end() { front = null; job?.cancel(); job = null }

    private suspend fun watch(pkg: String) {
        val session = SilverSession()
        try {
            delay(firstMs)
            while (settings.silverWatchEnabled) {
                // 카드가 떠 있으면 찍을 때마다 치워야 해 깜빡이므로 쉰다
                val again = visible(pkg) && !VilleCards.covering && session.saw(look())
                if (session.finished) return
                delay(if (again) againMs else gapMs)
            }
        } finally { ScreenText.close() }
    }

    private suspend fun look(): Map<SilverGauge, Int> {
        val image = shoot() ?: run { silver.note("화면을 찍지 못함"); return emptyMap() }
        return try {
            silver.read(read(image))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Silver", e.javaClass.simpleName)
            silver.note("글자 인식 실패(${e.javaClass.simpleName})")
            emptyMap()
        } finally { image.recycle() }
    }

    private fun visible(pkg: String): Boolean =
        svc.getSystemService(PowerManager::class.java).isInteractive &&
            !svc.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
            (svc.rootInActiveWindow?.packageName?.toString() ?: pkg) == pkg

    private fun keyboard() = Settings.Secure.getString(svc.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')

    /** 패키지 이름을 확인하지 못해 앱 이름으로 가린다. */
    private fun isGame(pkg: String) = games.getOrPut(pkg) {
        val pm = svc.packageManager
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("")
        label.filter { it.isLetterOrDigit() }.lowercase() in NAMES
    }

    private companion object { val NAMES = setOf("실버팰리스", "silverpalace") }
}
