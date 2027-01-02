package dev.eve.assistant

import android.app.Application
import dev.eve.assistant.data.SecureSettings
import eve.core.ConfirmGate
import dev.eve.assistant.routine.RoutineRepository
import dev.eve.assistant.ui.ChatController
import kotlinx.coroutines.MainScope

open class EveApp : Application() {
    val settings by lazy { SecureSettings(this) }
    val gate by lazy { ConfirmGate() }
    val routines by lazy { RoutineRepository(this) }
    val updater by lazy { dev.eve.assistant.update.AppUpdater(this, settings) }
    val axiom by lazy { dev.eve.assistant.axiom.AxiomRepository(this, settings) }
    val backup by lazy { dev.eve.assistant.backup.BackupRepository(this, dev.eve.assistant.backup.PhoneData(this)) { axiom.client } }
    val lifeLog by lazy { dev.eve.assistant.data.LifeStore(this, settings) }
    val payLog by lazy { dev.eve.assistant.aware.PayLog(this) }
    val perks: dev.eve.assistant.data.PerkStore by lazy {
        dev.eve.assistant.data.PerkStore(this, settings) { dev.eve.assistant.aware.PerkNotices.schedule(this, perks.book.value) }
    }
    val callFollowUps by lazy { dev.eve.assistant.call.CallFollowUpStore(this, settings) }
    val missedRelay by lazy { dev.eve.assistant.call.RelayStore(settings) }
    val calendar by lazy { dev.eve.assistant.calendar.CalendarRepo(this, settings) }
    val calendarJournal by lazy { dev.eve.assistant.calendar.CalendarJournalStore(this, settings) }
    val calendarActions by lazy { dev.eve.assistant.calendar.CalendarActions(this, calendar, calendarJournal, gate) }
    val departures by lazy { dev.eve.assistant.travel.DepartureAlerts(this, settings) }
    val rides by lazy { dev.eve.assistant.ride.Rides(this) }
    val brief by lazy { dev.eve.assistant.brief.MorningBrief(this) }
    val routineTimer by lazy { dev.eve.assistant.routine.RoutineTimer(this) }
    val genshin by lazy { dev.eve.assistant.game.Genshin(this) }
    val food by lazy { dev.eve.assistant.food.Food(this) }
    val silver by lazy { dev.eve.assistant.game.Silver(this) }
    val nap by lazy { dev.eve.assistant.power.BatteryNap(this) }
    val tickets by lazy { dev.eve.assistant.ticket.TicketWatcher(this, settings) }
    val compare by lazy { dev.eve.assistant.compare.CompareReports(this, settings) }
    val ticketProbe by lazy { dev.eve.assistant.ticket.TicketProbe(this) }
    val noticeSuggestions by lazy { dev.eve.assistant.aware.NoticeSuggestions() }
    val vocabulary by lazy { dev.eve.assistant.voice.Vocabulary(this) }
    val controller by lazy { ChatController(this, settings, gate, routines, MainScope(), axiom = axiom) }

    /** 화면이 닫혀도 끝까지 해야 하는 짧은 일(제안 저장 등). */
    val scope = MainScope()

    val crashes by lazy { CrashStore(this) }

    override fun onCreate() {
        super.onCreate()
        dev.eve.assistant.card.VilleFaceArt.load(this)
        crashes.install()
        backup.recover() // 되돌리다 앱이 죽었으면 원래대로. 다른 기능이 시작되기 전에.
        dev.eve.assistant.call.SirenSound.restore(this) // 울리다 앱이 죽었으면 볼륨을 되돌린다
        dev.eve.assistant.voice.Speaker.clearLeftovers(this)
        eve.core.ChatLog.sink = { crashes.recent.add(it); android.util.Log.i("EveChat", it) }
        dev.eve.assistant.axiom.scheduleAxiomSync(this, settings.axiomConfigured)
        if (settings.callFollowUpEnabled) dev.eve.assistant.call.scheduleCallWatch(this)
        if (settings.departureEnabled) departures.start()
        if (settings.briefEnabled) brief.schedule()
        genshin.reschedule()
        tickets.schedule()
        nap.start()
        rides.forgetOld()
        dev.eve.assistant.widget.VilleWidget.refresh(this) // 늘어난 채 앱이 죽었으면 숨긴 위성을 되돌린다
    }
}
