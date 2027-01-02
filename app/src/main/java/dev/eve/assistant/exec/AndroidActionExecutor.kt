package dev.eve.assistant.exec

import android.content.Context
import dev.eve.assistant.EveApp
import dev.eve.assistant.data.MemoryStore
import dev.eve.assistant.data.SecureSettings
import eve.core.Action
import eve.core.ActionExecutor
import eve.core.ActionGuard
import eve.core.ConfirmGate
import eve.core.SecurityContext
import eve.core.ToolCatalog
import eve.core.calc.Calc
import eve.core.compare.CompareAsk
import eve.core.memory.TalkKeeper
import eve.core.perk.Perk

/** 잠금·확인 규칙을 거친 뒤 묶음별 처리기에 넘긴다. */
class AndroidActionExecutor(
    context: Context,
    settings: SecureSettings,
    gate: ConfirmGate,
    memory: MemoryStore,
    talks: TalkKeeper,
    securityProvider: () -> SecurityContext,
    screenHooks: ScreenHooks,
    barcodeInPlace: suspend (Perk) -> Boolean = { false },
) : ActionExecutor {
    private val app = context.applicationContext as EveApp
    private val contacts = Contacts(context)
    private val launcher = Launcher(context, screenHooks.onLaunched)
    private val phone = PhoneHandler(context, launcher, contacts)
    private val apps = AppHandler(context, launcher, settings)
    private val web = WebHandler(launcher, settings)
    private val travel = TravelHandler(launcher, { app.departures }, { app.rides })
    private val gauges = GaugeHandler(context, launcher, settings)
    private val memories = MemoryHandler(memory, talks)
    private val life = LifeHandler { app.lifeLog }
    private val perks = PerkHandler { app.perks }
    private val screen = ScreenHandler(context, launcher, settings, screenHooks)

    private val barcodes = BarcodeHandler(context, launcher, settings, { app.perks }, screenHooks.routines, barcodeInPlace) { screen.run(Action.RunRoutine(it)) }

    private val guard = ActionGuard(
        security = securityProvider,
        confirm = { title, detail -> gate.ask(title, detail) },
        unlocker = screenHooks.unlocker,
    )

    override suspend fun execute(action: Action): String {
        val target = (action as? Action.SendSms)?.to ?: (action as? Action.Call)?.to
        val favorite = target != null && contacts.isFavorite(target)
        guard.check(action, favorite) {
            ToolCatalog.of(action).confirmText(action, target?.let { contacts.describe(it) }.orEmpty())
        }?.let { return it }
        return when (action) {
            is Action.Phone -> phone.run(action)
            is Action.Apps -> apps.run(action)
            is Action.Screen -> screen.run(action)
            is Action.Memory -> memories.run(action)
            is Action.Life -> life.run(action)
            is Action.Perks -> perks.run(action)
            is Action.Barcodes -> barcodes.run(action)
            is Action.Calendar -> app.calendarActions.run(action)
            is Action.Web -> web.run(action)
            is Action.CompareReport -> app.compare.start(CompareAsk(action.a, action.b, action.focus, action.product))
            is Action.Travel -> travel.run(action)
            is Action.Gauge -> gauges.run(action)
            is Action.Tickets -> app.tickets.run(action)
            is Action.SuggestMeal -> app.food.answer(action.ask)
            Action.GenshinStatus -> app.genshin.answer()
            Action.SilverStatus -> app.silver.answer()
            is Action.SetSilverEnergy -> app.silver.fix(action.energy)
            Action.LastWatched -> eve.core.doze.DozeText.answer(app.settings.dozeRecord, java.time.ZoneId.systemDefault())
            Action.DailyBrief -> app.brief.answer()
            is Action.Calculate -> Calc.eval(Calc.normalizeKoreanNumbers(action.expr))?.let(Calc::format)
                ?: "계산할 수 없는 식: ${action.expr}"
        }
    }

    /** 진행 중인 AI 화면 조작을 멈춘다([ScreenHandler.stop]). */
    fun stopScreen(fromReturn: Boolean = false) = screen.stop(fromReturn)
}
