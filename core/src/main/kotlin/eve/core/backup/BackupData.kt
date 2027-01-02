package eve.core.backup

import eve.core.EveJson
import eve.core.ListenRules
import eve.core.call.RelayContact
import eve.core.compare.ReportBook
import eve.core.life.LifeBook
import eve.core.memory.MemoryBook
import eve.core.perk.PerkBook
import eve.core.routine.Routine
import kotlinx.serialization.Serializable

/** 권한이 필요하거나 저절로 움직이는 기능. 되돌리면 꺼 두고, 켜져 있던 것만 "다시 켤 기능"으로 알려 준다. */
@Serializable
enum class AutoFeature(val label: String) {
    WAKE("이름 호출"),
    SCREEN_AGENT("AI 화면 조작"),
    CALL_FOLLOW_UP("통화 후 할 일"),
    MISSED_RELAY("부재중 비상 안내"),
    NOTICE_AWARE("알림 인식"),
    SCREEN_AWARE("화면 인식"),
    CHAT_AWARE("대화 인식"),
    AD_SKIP("유튜브 광고 건너뛰기"),
    DEPARTURE("출발 알림"),
    USAGE_LOG("사용 기록 보내기"),
    PAY_LOG("결제 문자 자동 기록"),
    BRIEF("아침 브리핑"),
    GENSHIN_DAILY("원신 일퀘 알림"),
    GENSHIN_TRANSFORMER("원신 변환기 알림"),
    SILVER_WATCH("실버 팰리스 화면 읽기"),
}

/**
 * 백업에 담는 설정. 여기 적은 것만 담긴다 — API 키 같은 비밀 값이 실수로 들어가지 않게,
 * 설정 전체를 훑어 담지 않는다. 폰에 묶인 값(캘린더 번호, 마지막 확인 시각 등)도 넣지 않는다.
 */
@Serializable
data class BackupSettings(
    val baseUrl: String,
    val model: String,
    val fallbackModel: String,
    val strongModel: String,
    val thinkingEffort: String,
    val ttsEnabled: Boolean,
    val voiceMale: Boolean,
    val interpretLang: String,
    val interpretSpeak: Boolean,
    val assistantName: String,
    val homeSsid: String? = null,
    val away: Boolean,
    val sleepHours: Int,
    val heavyUseHours: Int,
    val drop: Boolean,
    val charging: Boolean,
    val headset: Boolean,
    val wakeThreshold: Float,
    val speakerThreshold: Float,
    val styleEndings: List<String>,
    val departureBufferMin: Int,
    val tmapDailyLimit: Int,
    val awareExcludedApps: List<String>,
    val talkMemoryEnabled: Boolean,
    /** 결제 문자를 바로 적어도 된다고 한 보낸 사람. null이면 이 칸이 없던 백업이라 폰의 것을 둔다. */
    val payLogSenders: List<String>? = null,
    /** 주문 화면에서 혜택 알려주기. null이면 이 칸이 없던 백업. */
    val perkAwareEnabled: Boolean? = null,
    /** 말하는 중에 끊기. null이면 이 칸이 없던 백업. */
    val bargeInEnabled: Boolean? = null,
    /** 아침 브리핑에 넣을 항목. null이면 이 칸이 없던 백업. */
    val briefParts: List<String>? = null,
    /** 예비 서비스의 주소와 모델(키는 안 담는다). null이면 이 칸이 없던 백업. */
    val spareUrl: String? = null,
    val spareModel: String? = null,
    /** 원신 일퀘를 확인할 시각. 로그인은 담지 않는다. */
    val genshinDailyHour: Int? = null,
    /** 장 보는 마트. null이면 이 칸이 없던 백업. */
    val foodMarts: List<String>? = null,
    /** 배터리가 적을 때 절전을 물을지. null이면 이 칸이 없던 백업. */
    val batteryNap: Boolean? = null,
    /** 잠들면 끄기. null이면 이 칸이 없던 백업. */
    val dozeOff: Boolean? = null,
) {
    val listenRules get() = ListenRules(away, sleepHours, heavyUseHours, drop, charging, headset)
}

@Serializable
data class BackupRelay(
    val watched: List<RelayContact> = emptyList(),
    val emergency: List<RelayContact> = emptyList(),
    val tellEmergency: Boolean = true,
    val siren: Boolean = false,
)

@Serializable
data class BackupData(
    val schema: Int = SCHEMA,
    val memory: MemoryBook,
    val routines: List<Routine>,
    val settings: BackupSettings,
    val relay: BackupRelay = BackupRelay(),
    /** 백업할 때 켜져 있던 자동 기능. */
    val enabled: Set<AutoFeature> = emptySet(),
    /** null이면 담지 않은 것(형식 1 백업이거나 파일을 열 수 없었음). 되돌릴 때 폰의 기록을 그대로 둔다. */
    val lifeLog: LifeBook? = null,
    /** null이면 담지 않은 것(형식 3까지의 백업이거나 파일을 열 수 없었음). */
    val perks: PerkBook? = null,
    /** null이면 담지 않은 것(형식 4까지의 백업이거나 파일이 깨졌음). */
    val reports: ReportBook? = null,
) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)
    /** 되돌리면 사라지는, 이 백업 뒤에 폰에 적은 기록 수. */
    fun lostEntries(phone: LifeBook?): Int {
        val kept = lifeLog?.entries?.mapTo(HashSet()) { it.id } ?: return 0
        return phone?.entries.orEmpty().count { it.id !in kept }
    }
    /** 되돌리면 사라지는 혜택 수. */
    fun lostPerks(phone: PerkBook?): Int {
        val kept = perks?.perks?.mapTo(HashSet()) { it.id } ?: return 0
        return phone?.perks.orEmpty().count { it.id !in kept }
    }
    /** 되돌리면 사라지는 비교 레포트 수. */
    fun lostReports(phone: ReportBook): Int {
        val kept = reports?.reports?.mapTo(HashSet()) { it.id } ?: return 0
        return phone.reports.count { it.id !in kept }
    }
    fun summary(): String = "기억 ${memory.items.size}개, 루틴 ${routines.size}개, 설정" + (lifeLog?.let { ", 생활 기록 ${it.entries.size}건" } ?: "") +
        (perks?.let { ", 혜택 ${it.perks.size}개" } ?: "") + (reports?.let { ", 비교 레포트 ${it.reports.size}개" } ?: "")

    companion object {
        /** 2: 생활 기록. 3: 결제 문자 기록. 4: 혜택 지갑. 5: 비교 레포트. 6: 아침 브리핑. 옛 앱이 기록을 조용히 빠뜨리고 되돌리지 않게 올렸다. */
        const val SCHEMA = 6

        fun decode(json: String): BackupData {
            val schema = runCatching { EveJson.decodeFromString(Head.serializer(), json).schema }.getOrNull() ?: throw BackupUnreadable()
            if (schema > SCHEMA) throw BackupTooNew()
            return runCatching { EveJson.decodeFromString(serializer(), json) }.getOrNull() ?: throw BackupUnreadable()
        }
    }

    @Serializable
    private data class Head(val schema: Int)
}

/** 되돌리기 직전의 폰 상태. applying이 남아 있으면 바꾸다 꺼진 것이라 다음 실행 때 되돌린다. */
@Serializable
data class RestorePoint(val at: Long, val applying: Boolean, val before: BackupData) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)
    fun expired(now: Long) = !applying && now - at > KEEP_MS

    companion object {
        const val KEEP_MS = 7L * 24 * 3600 * 1000
        fun decode(json: String): RestorePoint? = runCatching { EveJson.decodeFromString(serializer(), json) }.getOrNull()
    }
}

/** 이 폰의 백업 상태. [ownsVault]가 아니면 보관함에 남의(예전 폰) 백업이 있을 때 먼저 묻는다. */
@Serializable
data class BackupState(
    val lastAt: Long? = null,
    val lastId: String? = null,
    val lastDigest: String? = null,
    val checkedAt: Long? = null,
    val ownsVault: Boolean = false,
    val lastError: String? = null,
) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)
    fun dueForAuto(now: Long) = checkedAt == null || now - checkedAt !in 0 until DAY_MS

    companion object {
        private const val DAY_MS = 24L * 3600 * 1000
        fun decode(json: String): BackupState = runCatching { EveJson.decodeFromString(serializer(), json) }.getOrDefault(BackupState())
    }
}

enum class BackupStep { ASK, SKIP, UPLOAD }

/** 새 폰이 예전 백업을 밀어내지 않게 하고, 바뀐 게 없으면 올리지 않는다(최근 7개가 "바뀐 7번"이 되게). */
fun nextBackupStep(state: BackupState, vaultIds: List<String>, digest: String): BackupStep = when {
    !state.ownsVault && vaultIds.isNotEmpty() -> BackupStep.ASK
    state.lastId != null && state.lastId in vaultIds && state.lastDigest == digest -> BackupStep.SKIP
    else -> BackupStep.UPLOAD
}
