package dev.eve.assistant.ticket

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.eve.assistant.EveApp
import dev.eve.assistant.data.SecureSettings
import eve.core.Action
import eve.core.EveJson
import eve.core.ticket.BusCheck
import eve.core.ticket.TicketBook
import eve.core.ticket.TicketDesk
import eve.core.ticket.TicketWatch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 표 감시 목록. 언제 어디 가는지 드러나므로 암호화해 둔다. */
private class TicketStore(context: Context, private val settings: SecureSettings) {
    private val file = File(context.filesDir, "tickets.enc")

    fun load(): TicketBook = runCatching {
        EveJson.decodeFromString(TicketBook.serializer(), settings.unseal(file.readText())!!)
    }.getOrDefault(TicketBook())

    fun save(b: TicketBook) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(settings.seal(EveJson.encodeToString(TicketBook.serializer(), b)))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}

/** 표 감시의 안드로이드 쪽: 때가 되면 깨어나 한 건 확인하고, 다음 알람을 건다. 판단은 [TicketDesk]. */
class TicketWatcher(
    private val app: EveApp,
    settings: SecureSettings,
    private val now: () -> Long = System::currentTimeMillis,
    private val check: suspend (from: String, to: String, date: LocalDate) -> BusCheck = { f, t, d -> checkBus(app, f, t, d) },
) {
    private val store = TicketStore(app, settings)
    private val zone: ZoneId get() = ZoneId.systemDefault()
    /** 같은 사이트에 한꺼번에 접속하지 않는다. */
    private val site = Mutex()
    private fun book() = store.load()

    suspend fun run(a: Action.Tickets): String = when (a) {
        is Action.TicketWatchStart -> start(a)
        Action.TicketWatchList -> TicketDesk.list(book().prune(now(), zone))
        is Action.TicketWatchStop -> {
            val (ids, reply) = TicketDesk.stop(book().prune(now(), zone), a.target)
            stop(ids)
            reply
        }
    }

    private suspend fun start(a: Action.TicketWatchStart): String {
        val book = book().prune(now(), zone)
        TicketDesk.refuse(a, book, Instant.ofEpochMilli(now()).atZone(zone).toLocalDateTime())?.let { return it }
        val draft = TicketDesk.draft(a, book, UUID.randomUUID().toString())
        val result = site.withLock { look(draft) }
        val s = TicketDesk.start(draft, result, now(), zone)
        s.watch?.let { store.save(book().put(it)); TicketNotices.cancel(app, it.id) }
        schedule()
        return s.reply
    }

    private suspend fun look(w: TicketWatch): BusCheck = try {
        check(w.from, w.to, LocalDate.parse(w.date))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) { // WebView가 업데이트 중이면 만들 때 예외가 난다
        BusCheck.Failed(e.javaClass.simpleName)
    }

    /** 때가 된 감시 하나를 확인한다. 수신기 시간이 짧아 한 번에 하나만. */
    suspend fun tick() {
        try {
            site.withLock {
                val at = now()
                val book = book().prune(at, zone)
                val due = book.due(at)
                if (due == null) { store.save(book); return@withLock }
                // 확인하다 앱이 죽어도 다음 차례는 돌아오게 먼저 적어 둔다.
                store.save(book.put(due.copy(nextAt = at + TicketDesk.EVERY_MS)))
                schedule()
                val result = look(due)
                if (book().find(due.id) == null) return@withLock // 그사이 껐다
                val (next, alert) = TicketDesk.after(due, result, now(), zone)
                store.save(if (next == null) book().remove(setOf(due.id)) else book().put(next))
                alert?.let { TicketNotices.show(app, it) }
            }
        } finally {
            schedule()
        }
    }

    fun stop(ids: Set<String>) {
        if (ids.isEmpty()) return
        store.save(book().remove(ids))
        ids.forEach { TicketNotices.cancel(app, it) }
        schedule()
    }

    /** 알려 준 뒤 이어서 본다. 이미 알려 준 편은 다시 울리지 않는다. */
    fun resume(id: String) {
        TicketNotices.cancel(app, id)
        val w = book().find(id) ?: return
        store.save(book().put(w.copy(paused = false, nextAt = now() + TicketDesk.EVERY_MS)))
        schedule()
    }

    /** 다음 확인 알람을 건다. 볼 것이 없으면 지운다. */
    fun schedule() {
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(app, 0, Intent(app, TicketReceiver::class.java).setAction(TicketReceiver.TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val at = book().nextAt()
        when {
            at == null -> am.cancel(pi)
            Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms() -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
}

/** 확인할 때가 됐을 때와 알림의 버튼. */
class TicketReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as EveApp
        val id = intent.getStringExtra(ID)
        when (intent.action) {
            RESUME -> id?.let(app.tickets::resume)
            STOP -> id?.let { app.tickets.stop(setOf(it)) }
            QUIET -> id?.let { TicketNotices.quiet(app, it) }
            TICK -> {
                val pending = goAsync()
                app.scope.launch { try { app.tickets.tick() } finally { pending.finish() } }
            }
        }
    }

    companion object {
        const val TICK = "dev.eve.assistant.TICKET_TICK"
        const val RESUME = "dev.eve.assistant.TICKET_RESUME"
        const val STOP = "dev.eve.assistant.TICKET_STOP"
        const val QUIET = "dev.eve.assistant.TICKET_QUIET"
        const val ID = "id"
    }
}

/** 재부팅·앱 업데이트·시계 변경 뒤에는 알람이 사라지거나 어긋나므로 다시 건다. */
class TicketBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED ->
                (context.applicationContext as EveApp).tickets.schedule()
        }
    }
}
