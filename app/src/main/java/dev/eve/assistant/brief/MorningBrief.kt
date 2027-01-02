package dev.eve.assistant.brief

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.CardButton
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import dev.eve.assistant.travel.currentLocation
import dev.eve.assistant.voice.Speaker
import eve.core.brief.Brief
import eve.core.brief.BriefData
import eve.core.brief.BriefPart
import eve.core.brief.BriefText
import eve.core.brief.BriefTime
import eve.core.brief.OpenMeteo
import eve.core.brief.Weather
import eve.core.game.GenshinText
import eve.core.game.SilverText
import eve.core.perk.PerkAlerts
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** 아침 브리핑: 재료를 모아 아침에 처음 잠금을 풀 때 카드로 띄운다. 글은 [BriefText]가 만든다. */
class MorningBrief(
    private val app: EveApp,
    private val now: () -> LocalDateTime = LocalDateTime::now,
    private val weather: suspend (LocalDateTime) -> Weather? = { at -> currentLocation(app, WEATHER_PLACE_MS)?.let { OpenMeteo(http).today(it, at) } },
) {
    private val s get() = app.settings
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val once = Mutex()
    private val speaker by lazy { Speaker(app, s) }

    private val unlocked = object : BroadcastReceiver() {
        // 잠금 화면을 안 쓰는 폰은 화면만 켜진다.
        override fun onReceive(context: Context, intent: Intent) {
            if (!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) onUnlock()
        }
    }

    /** 접근성 서비스가 켜져 있는 동안 잠금 해제를 지켜본다. */
    fun attach(service: EveAccessibilityService) {
        service.registerReceiver(unlocked, IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON) })
    }

    fun detach(service: EveAccessibilityService) { runCatching { service.unregisterReceiver(unlocked) } }

    fun onUnlock() { if (due()) app.scope.launch { showIfDue() } }

    private fun due() = s.briefEnabled && BriefTime.due(now(), s.briefShown)

    /** 아직 안 보여 줬으면 보여 준다. 잠금을 연달아 풀어도 한 장만. */
    suspend fun showIfDue() = once.withLock { if (due()) show() }

    /** 보여 줄 게 없거나 알림을 꺼 두었으면 false. 그때는 본 것으로 치지 않는다. */
    suspend fun show(): Boolean {
        val b = write() ?: return false
        withContext(Dispatchers.Main) { post(b) }
        val nm = app.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(VilleChannel.BRIEF.id)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        s.briefShown = now().toLocalDate().toString()
        seen(b)
        return true
    }

    /** 말로 물었을 때의 답. */
    suspend fun answer(): String = write()?.let { seen(it); (listOf(it.title) + it.lines).joinToString("\n") } ?: BriefText.NOTHING

    private suspend fun write(): Brief? = collect().let { BriefText.write(it, now(), zone) }

    /** 하나가 실패하거나 늦어도 나머지는 모은다. */
    private suspend fun collect(): BriefData = withContext(Dispatchers.IO) {
        val parts = s.briefParts
        val at = now()
        // 끊기지 않는 통신이 있어도 정한 시간만 기다리게 따로 돌린다.
        val sky = if (BriefPart.WEATHER in parts) app.scope.async(Dispatchers.IO) { runCatching { weather(at) }.getOrNull() } else null
        val game = if (BriefPart.GENSHIN in parts && app.genshin.book.value.login != null) app.scope.async(Dispatchers.IO) { runCatching { app.genshin.look() } } else null
        val day = at.toLocalDate()
        fun ms(d: java.time.LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val calendar = BriefPart.CALENDAR in parts && app.calendar.hasRead()
        BriefData(
            // 종일 일정은 UTC로 저장돼 있어 하루씩 넉넉히 읽고 BriefText가 거른다.
            events = if (calendar) runCatching { app.calendar.list(ms(day.minusDays(1)), ms(day.plusDays(2))) }.getOrNull() else null,
            leaves = if (calendar) runCatching { app.departures.leaveTimes() }.getOrDefault(emptyMap()) else emptyMap(),
            perks = if (BriefPart.PERK in parts) app.perks.book.value else null,
            life = if (BriefPart.SPEND in parts) app.lifeLog.book.value else null,
            weather = withTimeoutOrNull(WEATHER_WAIT_MS) { sky?.await() },
            // 늦거나 실패하면 마지막으로 본 값에 흐른 시간을 더해 보여 준다.
            games = listOfNotNull(
                game?.let { withTimeoutOrNull(GAME_WAIT_MS) { it.await() }; GenshinText.brief(app.genshin.book.value, at.atZone(zone).toInstant().toEpochMilli(), zone) },
                if (BriefPart.SILVER in parts) SilverText.brief(app.silver.state.value.values.toList(), at.atZone(zone).toInstant().toEpochMilli(), zone) else null,
            ),
        )
    }

    /** 브리핑에서 본 혜택은 10시에 다시 알리지 않는다. */
    private suspend fun seen(b: Brief) {
        if (BriefPart.GENSHIN in s.briefParts) app.genshin.told()
        if (b.perkIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            runCatching { app.perks.edit { book -> PerkAlerts.markShown(book, b.perkIds, now()).takeIf { it != book } to Unit } }
        }
    }

    private fun post(b: Brief) {
        val open = VilleNotices.openApp(app)
        val text = b.text.ifEmpty { null }
        val game = when (b.topGame) { null -> null; SilverText.NAME -> app.silver.openGame(); else -> app.genshin.openGame() }
        VilleNotices.post(app, VilleChannel.BRIEF, TAG, ID,
            VilleNotices.builder(app, VilleChannel.BRIEF, b.title, b.text, "아침 브리핑이 있어요").setContentIntent(open),
            b.title, text,
            listOfNotNull(VilleNotices.close(TAG, ID) { speaker.stop() }, game?.let { VilleNotices.press("게임 열기", TAG, ID, it) { speaker.stop() } }, CardButton("읽어 줘") { speaker.speak(b.spoken, force = true) }),
            quiet = true, lines = MAX_LINES)
    }

    // ---- 켜고 끄기 ----

    fun setEnabled(on: Boolean) {
        s.briefEnabled = on
        app.genshin.reschedule() // 새벽에 끝난 변환기를 누가 알릴지가 바뀐다
        if (on) schedule() else {
            WorkManager.getInstance(app).cancelUniqueWork(WORK)
            VilleNotices.cancel(app, TAG, ID)
        }
    }

    /** 접근성이 꺼져 있을 때를 위해 아침마다 한 번 깨어난다. */
    fun schedule() {
        val at = now()
        val wait = Duration.between(at, BriefTime.nextFallback(at)).toMinutes() + 1
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BriefWorker>(1, TimeUnit.DAYS).setInitialDelay(wait, TimeUnit.MINUTES).build())
    }

    companion object {
        const val TAG = "brief"
        const val ID = 0x5E
        private const val WORK = "morning_brief"
        private const val MAX_LINES = 16
        private const val WEATHER_WAIT_MS = 6_000L
        private const val GAME_WAIT_MS = 6_000L
        /** 날씨에는 몇 시간 전 위치여도 된다. */
        private const val WEATHER_PLACE_MS = 3 * 3_600_000L
        private val http by lazy { OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build() }
    }
}

/** 접근성이 꺼져 있으면 잠금 해제를 못 보므로 아침에 알림으로 보낸다. */
class BriefWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (EveAccessibilityService.instance == null) (applicationContext as EveApp).brief.showIfDue()
        return Result.success()
    }
}
