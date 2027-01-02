package dev.eve.assistant.travel

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.CalendarContract
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.eve.assistant.EveApp
import dev.eve.assistant.data.SecureSettings
import eve.core.Action
import eve.core.calendar.CalEvent
import eve.core.calendar.parseWhen
import eve.core.ride.RideStart
import eve.core.travel.DepartureBook
import eve.core.travel.DepartureEngine
import eve.core.travel.DepartureNotice
import eve.core.travel.DeparturePorts
import eve.core.travel.GeoPoint
import eve.core.travel.NearbyResult
import eve.core.travel.PlaceFinder
import eve.core.travel.TmapPlaces
import eve.core.travel.TmapTransit
import eve.core.travel.TransitRouter
import eve.core.travel.TripStage
import eve.core.travel.leaveAt
import eve.core.travel.nearbyPlaces
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient

private const val WATCH = "departure_calendar_watch"
private const val SCAN = "departure_scan"
/** 알람 수신기가 쓸 수 있는 시간(시스템 제한 60초)보다 짧게. */
private const val BUDGET_MS = 45_000L
private const val NEARBY_FRESH_MS = 30_000L

/** 출발 알림의 안드로이드 쪽: 엔진에 위치·일정·키를 대 주고, 엔진이 말한 시각에 깨운다. */
class DepartureAlerts(private val app: EveApp, private val settings: SecureSettings) {
    private val store = DepartureStore(app, settings)
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS).callTimeout(8, TimeUnit.SECONDS)
        .build()

    private val ports = object : DeparturePorts {
        override val zone: ZoneId get() = ZoneId.systemDefault()
        override val bufferMin get() = settings.departureBufferMin
        override val dailyLimit get() = settings.tmapDailyLimit
        override val places: PlaceFinder get() = TmapPlaces(http, settings.tmapKey)
        override val router: TransitRouter get() = TmapTransit(http, settings.tmapKey)
        override suspend fun events(from: Long, to: Long): List<CalEvent>? =
            if (app.calendar.hasRead()) runCatching { app.calendar.list(from, to) }.getOrNull() else null
        override suspend fun location(): GeoPoint? = currentLocation(app)
        override fun load(): DepartureBook = store.load()
        override fun save(b: DepartureBook) = store.save(b)
        override fun notify(n: DepartureNotice) { if (settings.departureEnabled) DepartureNotices.show(app, n) }
        override fun dismiss(key: String) = DepartureNotices.cancel(app, key)
    }
    private val engine = DepartureEngine(ports)

    /** 말로 시킨 일. */
    suspend fun run(a: Action): String = withContext(Dispatchers.IO) {
        fun ms(s: String) = parseWhen(s, ports.zone)?.first
        if (a is Action.DepartureCancel) return@withContext engine.cancel(a.to, a.arriveBy?.let(::ms)).also { wake() }
        when {
            settings.tmapKey.isBlank() -> return@withContext "설정 > 출발 알림에서 TMAP 키를 넣어 줘"
            !hasLocation(app) -> return@withContext "설정 > 출발 알림에서 위치 권한을 허용해 줘"
        }
        when (a) {
            is Action.TravelTime -> engine.travelTime(a.to, a.arriveBy?.let(::ms))
            is Action.DepartureAlert ->
                if (!settings.departureEnabled) "설정 > 출발 알림을 먼저 켜 줘"
                else ms(a.arriveBy)?.let { engine.reserve(a.to, it) }.also { wake() } ?: "시각을 못 알아들었어"
            else -> "지원하지 않는 동작"
        }
    }

    /** 내릴 곳까지의 길. 출발 알림을 꺼 둬도 된다. */
    suspend fun planRide(to: String): RideStart = withContext(Dispatchers.IO) {
        when {
            settings.tmapKey.isBlank() -> RideStart.Missed("설정 > 출발 알림에서 TMAP 키를 넣어 줘")
            !hasLocation(app) -> RideStart.Missed("설정 > 내릴 역 깨우기에서 위치 권한을 허용해 줘")
            else -> engine.planRide(to)
        }
    }

    /** 가까운 곳. 걷는 중일 수 있어 위치를 새로 잡는다. */
    suspend fun nearby(query: String): NearbyResult = withContext(Dispatchers.IO) {
        when {
            settings.tmapKey.isBlank() -> NearbyResult.Missed("설정 > 출발 알림에서 TMAP 키를 넣어 줘")
            !hasLocation(app) -> NearbyResult.Missed("설정 > 출발 알림에서 위치 권한을 허용해 줘")
            else -> nearbyPlaces(TmapPlaces(http, settings.tmapKey), currentLocation(app, NEARBY_FRESH_MS), query)
        }
    }

    /** 이미 계산해 둔 나갈 시각(일정 ref → epoch ms). 새로 조회하지 않는다. */
    fun leaveTimes(): Map<String, Long> = if (!settings.departureEnabled) emptyMap() else
        store.load().trips.filter { it.stage != TripStage.DONE }.mapNotNull { t -> leaveAt(t, settings.departureBufferMin)?.let { t.key to it } }.toMap()

    suspend fun mute(key: String) {
        DepartureNotices.cancel(app, key)
        withContext(Dispatchers.IO) { engine.mute(key) }
    }

    /** 뒤에서 한 번 돌리고 다음 알람을 건다. */
    fun wake() { app.scope.launch { refresh() } }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        if (!settings.departureEnabled) return@withContext
        val next = try {
            withTimeout(BUDGET_MS) { engine.tick() }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            engine.wakeAfterFailure()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            engine.wakeAfterFailure()
        }
        schedule(if (settings.departureEnabled) next else null)
    }

    fun setEnabled(on: Boolean) {
        settings.departureEnabled = on
        if (on) { start(); return }
        WorkManager.getInstance(app).run { cancelUniqueWork(WATCH); cancelUniqueWork(SCAN) }
        schedule(null)
        store.save(store.load()) // 꺼진 상태로 저장하면 예약이 지워진다
        DepartureNotices.cancelAll(app)
    }

    /** 켜져 있을 때 감시를 걸고 바로 한 번 확인한다. */
    fun start() {
        if (!settings.departureEnabled) return
        watchCalendar(ExistingWorkPolicy.KEEP)
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(SCAN, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DepartureScanWorker>(6, TimeUnit.HOURS).build())
        wake()
    }

    /** 캘린더가 바뀌면 깨어난다. 한 번 쓰면 없어지므로 다시 걸어야 한다. */
    fun watchCalendar(policy: ExistingWorkPolicy) {
        val req = OneTimeWorkRequestBuilder<DepartureCalendarWorker>()
            .setConstraints(Constraints.Builder()
                .addContentUriTrigger(CalendarContract.CONTENT_URI, true)
                .setTriggerContentUpdateDelay(10, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(1, TimeUnit.MINUTES)
                .build())
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WATCH, policy, req)
    }

    private fun schedule(at: Long?) {
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(app, 0,
            Intent(app, DepartureReceiver::class.java).setAction(DepartureReceiver.ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == null) { am.cancel(pi); return }
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }
}

/** 끝날 때까지 폰을 깨워 둔 채로 돌린다. */
private fun BroadcastReceiver.runAsync(context: Context, block: suspend (DepartureAlerts) -> Unit) {
    val app = context.applicationContext as EveApp
    val pending = goAsync()
    app.scope.launch { try { block(app.departures) } finally { pending.finish() } }
}

/** 우리가 건 알람과 알림의 [이번엔 끄기]. */
class DepartureReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TICK -> runAsync(context) { it.refresh() }
            ACTION_MUTE -> intent.getStringExtra(EXTRA_KEY)?.let { key -> runAsync(context) { it.mute(key) } }
        }
    }

    companion object {
        const val ACTION_TICK = "dev.eve.assistant.DEPARTURE_TICK"
        const val ACTION_MUTE = "dev.eve.assistant.DEPARTURE_MUTE"
        const val EXTRA_KEY = "key"
    }
}

/** 재부팅·앱 업데이트·시계 변경 뒤에는 알람이 사라지거나 어긋나므로 다시 건다. */
class DepartureBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED ->
                runAsync(context) { it.refresh() }
        }
    }
}

class DepartureCalendarWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as EveApp
        if (!app.settings.departureEnabled) return Result.success()
        app.departures.refresh()
        app.departures.watchCalendar(ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}

class DepartureScanWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        (applicationContext as EveApp).departures.refresh()
        return Result.success()
    }
}
