package dev.eve.assistant.backup

import dev.eve.assistant.EveApp
import dev.eve.assistant.call.scheduleCallWatch
import dev.eve.assistant.wake.WakeService
import eve.core.ThinkingEffort
import eve.core.backup.AutoFeature
import eve.core.backup.BackupData
import eve.core.backup.BackupRelay
import eve.core.backup.BackupSettings
import eve.core.brief.BriefPart
import eve.core.food.FoodMart
import eve.core.interpret.InterpretLang
import java.io.IOException

/** 백업할 폰 데이터를 읽고 바꾼다. */
interface BackupSource {
    fun read(): BackupData
    /** 기억·루틴·설정을 통째로 바꾸고, 자동 기능은 [enable]에 있는 것만 켠다. 실패하면 던진다. */
    fun write(data: BackupData, enable: Set<AutoFeature>)
}

class PhoneData(private val app: EveApp) : BackupSource {
    private val s get() = app.settings

    override fun read(): BackupData {
        val relay = app.missedRelay.get()
        val rules = s.listenRules
        return BackupData(
            memory = app.controller.memory.book.value,
            routines = app.routines.routines.value,
            settings = BackupSettings(
                baseUrl = s.baseUrl, model = s.model, fallbackModel = s.fallbackModel, strongModel = s.strongModel,
                thinkingEffort = s.thinkingEffort.name, ttsEnabled = s.ttsEnabled, voiceMale = s.voiceMale,
                interpretLang = s.interpretLang.name, interpretSpeak = s.interpretSpeak,
                assistantName = s.assistantName, homeSsid = s.homeSsid,
                away = rules.away, sleepHours = rules.sleepHours, heavyUseHours = rules.heavyUseHours,
                drop = rules.drop, charging = rules.charging, headset = rules.headset,
                wakeThreshold = s.wakeThreshold, speakerThreshold = s.speakerThreshold, styleEndings = s.styleEndings,
                departureBufferMin = s.departureBufferMin, tmapDailyLimit = s.tmapDailyLimit,
                awareExcludedApps = s.awareExcludedApps.sorted(), talkMemoryEnabled = s.talkMemoryEnabled,
                payLogSenders = s.payLogSenders.sorted(), perkAwareEnabled = s.perkAwareEnabled,
                bargeInEnabled = s.bargeInEnabled, briefParts = s.briefParts.map { it.name },
                spareUrl = s.spareUrl, spareModel = s.spareModel, genshinDailyHour = s.genshinDailyHour,
                foodMarts = s.foodMarts.map { it.name }, batteryNap = s.batteryNapEnabled, dozeOff = s.dozeEnabled,
            ),
            relay = BackupRelay(relay.watched, relay.emergency, relay.tellEmergency, relay.siren),
            enabled = AutoFeature.entries.filterTo(sortedSetOf(), ::isOn),
            lifeLog = app.lifeLog.book.value,
            perks = app.perks.book.value,
            reports = app.compare.store.backup(),
        )
    }

    override fun write(data: BackupData, enable: Set<AutoFeature>) {
        AutoFeature.entries.forEach { if (isOn(it)) set(it, false) } // 바꾸는 동안 문자 전송 같은 일이 없게 먼저 끈다
        app.controller.memory.replace(data.memory)
        app.routines.replaceAll(data.routines)
        data.lifeLog?.let(app.lifeLog::replace)
        data.perks?.let(app.perks::replace)
        data.reports?.let(app.compare.store::replace)
        data.settings.let { b ->
            s.baseUrl = b.baseUrl; s.model = b.model; s.fallbackModel = b.fallbackModel; s.strongModel = b.strongModel
            s.thinkingEffort = ThinkingEffort.of(b.thinkingEffort); s.ttsEnabled = b.ttsEnabled; s.voiceMale = b.voiceMale
            InterpretLang.entries.firstOrNull { it.name == b.interpretLang }?.let { s.interpretLang = it }
            s.interpretSpeak = b.interpretSpeak; s.assistantName = b.assistantName; s.homeSsid = b.homeSsid
            s.listenRules = b.listenRules; s.wakeThreshold = b.wakeThreshold; s.speakerThreshold = b.speakerThreshold
            s.styleEndings = b.styleEndings; s.departureBufferMin = b.departureBufferMin; s.tmapDailyLimit = b.tmapDailyLimit
            s.awareExcludedApps = b.awareExcludedApps.toSet(); s.talkMemoryEnabled = b.talkMemoryEnabled
            b.payLogSenders?.let { s.payLogSenders = it.toSet() }
            b.perkAwareEnabled?.let { s.perkAwareEnabled = it }
            b.bargeInEnabled?.let { s.bargeInEnabled = it }
            b.spareUrl?.let { s.spareUrl = it }
            b.genshinDailyHour?.let { s.genshinDailyHour = it }
            b.foodMarts?.let { names -> s.foodMarts = FoodMart.entries.filterTo(HashSet()) { it.name in names } }
            b.batteryNap?.let(app.nap::setEnabled)
            b.dozeOff?.let { s.dozeEnabled = it }
            b.spareModel?.let { s.spareModel = it }
            b.briefParts?.let { names -> s.briefParts = BriefPart.entries.filterTo(HashSet()) { it.name in names } }
        }
        app.missedRelay.update {
            it.copy(watched = data.relay.watched, emergency = data.relay.emergency,
                tellEmergency = data.relay.tellEmergency, siren = data.relay.siren)
        }
        enable.forEach { set(it, true) }
        if (!s.flush()) throw IOException("설정을 저장하지 못함")
    }

    private fun isOn(f: AutoFeature): Boolean = when (f) {
        AutoFeature.WAKE -> s.wakeEnabled
        AutoFeature.SCREEN_AGENT -> s.screenAgentEnabled
        AutoFeature.CALL_FOLLOW_UP -> s.callFollowUpEnabled
        AutoFeature.MISSED_RELAY -> app.missedRelay.get().enabled
        AutoFeature.NOTICE_AWARE -> s.noticeAwareEnabled
        AutoFeature.SCREEN_AWARE -> s.screenAwareEnabled
        AutoFeature.CHAT_AWARE -> s.chatAwareEnabled
        AutoFeature.AD_SKIP -> s.adSkipEnabled
        AutoFeature.DEPARTURE -> s.departureEnabled
        AutoFeature.USAGE_LOG -> s.usageLogEnabled
        AutoFeature.PAY_LOG -> app.payLog.enabled
        AutoFeature.BRIEF -> s.briefEnabled
        AutoFeature.GENSHIN_DAILY -> s.genshinDaily
        AutoFeature.GENSHIN_TRANSFORMER -> s.genshinTransformer
        AutoFeature.SILVER_WATCH -> s.silverWatchEnabled
    }

    /** 다시 켤 때는 지금부터 본다. 꺼져 있던 사이의 통화·부재중에 뒤늦게 반응하지 않게. */
    private fun set(f: AutoFeature, on: Boolean) {
        val now = System.currentTimeMillis()
        when (f) {
            AutoFeature.WAKE -> { s.wakeEnabled = on; if (on) WakeService.start(app) else WakeService.stop(app) }
            AutoFeature.SCREEN_AGENT -> s.screenAgentEnabled = on
            AutoFeature.CALL_FOLLOW_UP -> { s.callFollowUpEnabled = on; if (on) { s.callWatermark = now / 1000; scheduleCallWatch(app) } }
            AutoFeature.MISSED_RELAY -> app.missedRelay.update { it.copy(enabled = on, since = if (on) now else it.since) }
            AutoFeature.NOTICE_AWARE -> s.noticeAwareEnabled = on
            AutoFeature.SCREEN_AWARE -> s.screenAwareEnabled = on
            AutoFeature.CHAT_AWARE -> s.chatAwareEnabled = on
            AutoFeature.AD_SKIP -> s.adSkipEnabled = on
            AutoFeature.DEPARTURE -> app.departures.setEnabled(on)
            AutoFeature.USAGE_LOG -> s.usageLogEnabled = on
            AutoFeature.PAY_LOG -> app.payLog.enabled = on
            AutoFeature.BRIEF -> app.brief.setEnabled(on)
            AutoFeature.GENSHIN_DAILY -> { s.genshinDaily = on; app.genshin.reschedule() }
            AutoFeature.GENSHIN_TRANSFORMER -> { s.genshinTransformer = on; app.genshin.reschedule() }
            AutoFeature.SILVER_WATCH -> s.silverWatchEnabled = on
        }
    }
}
