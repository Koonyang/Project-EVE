package dev.eve.assistant.game

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebStorage
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.brief.BriefPart
import eve.core.game.GenshinAlerts
import eve.core.game.GenshinBook
import eve.core.game.GenshinLogin
import eve.core.game.GenshinNews
import eve.core.game.GenshinNotice
import eve.core.game.GenshinPrefs
import eve.core.game.GenshinState
import eve.core.game.GenshinText
import eve.core.game.HoyoCookie
import eve.core.game.HoyoLab
import eve.core.game.HoyoResult
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

const val HOYOLAB_URL = "https://www.hoyolab.com/"

/** 원신: HoYoLAB에서 레진·일퀘·변환기를 보고 알린다. 판단은 [GenshinAlerts], 글은 [GenshinText]. */
class Genshin(
    private val app: EveApp,
    private val now: () -> Long = System::currentTimeMillis,
    private val lab: HoyoLab = HoyoLab(OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()),
) {
    private val s get() = app.settings
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val turn = Mutex()
    private val _book by lazy { MutableStateFlow(GenshinBook.decode(s.genshin)) }
    val book: StateFlow<GenshinBook> get() = _book.asStateFlow()

    private fun save(b: GenshinBook) { _book.value = b; s.genshin = b.takeIf { it.login != null }?.encode() }

    private fun prefs() = GenshinPrefs(s.genshinDaily, s.genshinDailyHour, s.genshinTransformer,
        briefTells = s.briefEnabled && BriefPart.GENSHIN in s.briefParts)

    /** 로그인 창의 쿠키로 연결한다. 안 되면 까닭, 되면 null. */
    suspend fun connect(cookies: String?): String? = turn.withLock {
        val cookie = HoyoCookie.pick(cookies) ?: return GenshinText.why(HoyoResult.LoginNeeded)
        val account: HoyoResult<GenshinLogin> = lab.findAccount(cookie)
        if (account !is HoyoResult.Ok) return GenshinText.why(account)
        val state: HoyoResult<GenshinState> = lab.notes(account.value)
        if (state !is HoyoResult.Ok) return GenshinText.why(state)
        save(GenshinBook.connected(account.value, state.value))
        schedule()
        null
    }

    suspend fun disconnect() = turn.withLock { save(GenshinBook()); schedule(); GenshinNews.entries.forEach { VilleNotices.cancel(app, TAG, it.ordinal) } }

    /** 지금 값을 물어 적는다. 못 가져오면 마지막 값. */
    suspend fun look(): HoyoResult<GenshinState>? = turn.withLock {
        val login = _book.value.login ?: return null
        lab.notes(login).also { save(_book.value.absorb(it)); schedule() }
    }

    /** 말로 물었을 때의 답. */
    suspend fun answer(): String {
        val r = look()
        told()
        return GenshinText.status(_book.value, now(), zone) + if (r == null || r is HoyoResult.Ok || r == HoyoResult.LoginNeeded) "" else "\n(${GenshinText.why(r)})"
    }

    /** 변환기를 쓸 수 있다고 보여 줬으면 다시 알리지 않는다. */
    suspend fun told() = turn.withLock { if (_book.value.login != null) { save(_book.value.told(now())); schedule() } }

    /** 예약한 때가 됐을 때. 때가 아니면(재부팅 등) 예약만 다시 한다. */
    suspend fun tick() = turn.withLock {
        val b = _book.value
        val due = GenshinAlerts.next(b, prefs(), now(), zone)
        if (due != null && due <= now()) {
            val (next, news) = GenshinAlerts.tick(b, prefs(), lab.notes(b.login!!), now(), zone)
            save(next)
            withContext(Dispatchers.Main) { news.forEach(::post) }
        }
        schedule()
    }

    /** 화면이나 설정에서 부른다. */
    fun reschedule() = schedule()

    private fun schedule() {
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(app, 0, Intent(app, GenshinReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val at = GenshinAlerts.next(_book.value, prefs(), now(), zone)
        if (at == null) { am.cancel(pi); return }
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** 게임을 여는 것. 안 깔려 있으면 null. */
    fun openGame(): PendingIntent? = app.packageManager.getLaunchIntentForPackage(PACKAGE)
        ?.let { PendingIntent.getActivity(app, 1, it, PendingIntent.FLAG_IMMUTABLE) }

    private fun post(n: GenshinNotice) {
        val id = n.kind.ordinal
        val game = if (n.kind == GenshinNews.LOGIN) null else openGame()
        val open = game ?: VilleNotices.openApp(app)
        VilleNotices.post(app, VilleChannel.GENSHIN, TAG, id,
            VilleNotices.builder(app, VilleChannel.GENSHIN, n.title, n.text, "원신 알림이 있어요").setContentIntent(open),
            n.title, n.text,
            listOfNotNull(VilleNotices.close(TAG, id),
                if (game != null) VilleNotices.press("원신 열기", TAG, id, game)
                else if (n.kind == GenshinNews.LOGIN) VilleNotices.press("빌레 열기", TAG, id, open) else null))
    }

    companion object {
        const val TAG = "genshin"
        private const val PACKAGE = "com.miHoYo.GenshinImpact"

        /** 로그인 창이 폰에 남긴 쿠키와 저장소를 지운다. 필요한 것만 암호화해 따로 둔다. */
        fun forgetWebLogin() {
            CookieManager.getInstance().run { removeAllCookies(null); flush() }
            WebStorage.getInstance().deleteAllData()
        }
    }
}

/** 예약한 때, 그리고 재부팅·업데이트·시각 변경 뒤. */
class GenshinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as EveApp
        val pending = goAsync()
        app.scope.launch { try { app.genshin.tick() } finally { pending.finish() } }
    }
}
class GenshinBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in ACTIONS) GenshinReceiver().onReceive(context, intent)
    }

    private companion object {
        val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
    }
}
