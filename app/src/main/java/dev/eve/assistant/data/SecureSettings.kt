package dev.eve.assistant.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import eve.core.DEFAULT_NAME
import eve.core.DEFAULT_STYLE_ENDINGS
import eve.core.ListenRules
import eve.core.PRESETS
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureSettings(context: Context) {
    private val prefs = context.getSharedPreferences("eve_settings", Context.MODE_PRIVATE)

    init {
        // 더는 안 쓰는 네이버 검색 키를 남겨 두지 않는다.
        if (prefs.contains("naver_id") || prefs.contains("naver_secret")) prefs.edit().remove("naver_id").remove("naver_secret").apply()
    }

    var baseUrl: String
        get() = prefs.getString("base_url", null) ?: PRESETS[0].baseUrl
        set(v) = prefs.edit().putString("base_url", v.trim()).apply()

    var model: String
        get() = prefs.getString("model", null) ?: PRESETS[0].defaultModel
        set(v) = prefs.edit().putString("model", v.trim()).apply()

    /** 원래 모델이 과부하(503 등)일 때 그 요청만 대신 쓸 모델. 비면 안 씀. */
    var fallbackModel: String
        get() = prefs.getString("fallback_model", null).orEmpty()
        set(v) = prefs.edit().putString("fallback_model", v.trim()).apply()

    /** 어려운 질문만 넘길 센 모델. 비면 안 씀. */
    var strongModel: String
        get() = prefs.getString("strong_model", null).orEmpty()
        set(v) = prefs.edit().putString("strong_model", v.trim()).apply()

    /** 대화할 때 추론형 모델의 생각 강도. */
    var thinkingEffort: eve.core.ThinkingEffort
        get() = eve.core.ThinkingEffort.of(prefs.getString("thinking_effort", null))
        set(v) = prefs.edit().putString("thinking_effort", v.name).apply()

    var ttsEnabled: Boolean
        get() = prefs.getBoolean("tts", true)
        set(v) = prefs.edit().putBoolean("tts", v).apply()

    /** 읽어주는 목소리: false=여성(기본), true=남성. */
    var voiceMale: Boolean
        get() = prefs.getBoolean("voice_male", false)
        set(v) = prefs.edit().putBoolean("voice_male", v).apply()

    /** 말로 지시할 때 쓸 음성 인식기의 패키지 이름. 빈 문자열이면 자동. */
    var recognizerPackage: String
        get() = prefs.getString("recognizer_package", "") ?: ""
        set(v) = prefs.edit().putString("recognizer_package", v).apply()

    /** 통역 상대의 언어. 마지막에 쓴 것. */
    var interpretLang: eve.core.interpret.InterpretLang
        get() = prefs.getString("interpret_lang", null)
            ?.let { v -> eve.core.interpret.InterpretLang.entries.firstOrNull { it.name == v } }
            ?: eve.core.interpret.InterpretLang.EN
        set(v) = prefs.edit().putString("interpret_lang", v.name).apply()

    /** 통역한 문장을 소리 내어 읽을지. */
    var interpretSpeak: Boolean
        get() = prefs.getBoolean("interpret_speak", true)
        set(v) = prefs.edit().putBoolean("interpret_speak", v).apply()

    /** 통역 화면의 데이터 안내를 봤는지. */
    var interpretNoticeSeen: Boolean
        get() = prefs.getBoolean("interpret_notice_seen", false)
        set(v) = prefs.edit().putBoolean("interpret_notice_seen", v).apply()

    var apiKey: String
        get() = prefs.getString("api_key", null)?.let { decrypt(it) }.orEmpty()
        set(v) = prefs.edit().putString("api_key", encrypt(v.trim())).apply()

    /** 엑시옴(분석 서버) 주소. 비면 엑시옴을 안 쓴다. */
    var axiomUrl: String
        get() = prefs.getString("axiom_url", null).orEmpty()
        set(v) = prefs.edit().putString("axiom_url", v.trim()).apply()

    /** 빌레 전용 엑시옴 키. API 키와 같은 방식으로 암호화. */
    var axiomKey: String
        get() = prefs.getString("axiom_key", null)?.let { decrypt(it) }.orEmpty()
        set(v) = prefs.edit().putString("axiom_key", encrypt(v.trim())).apply()

    val axiomConfigured: Boolean get() = axiomUrl.isNotBlank() && axiomKey.isNotBlank()

    fun axiomMode(f: eve.core.axiom.AxiomFeature): eve.core.axiom.AxiomMode =
        prefs.getString("axiom_mode_${f.wire}", null)
            ?.let { v -> eve.core.axiom.AxiomMode.entries.firstOrNull { it.name == v } }
            ?: eve.core.axiom.AxiomMode.ASSIST

    fun setAxiomMode(f: eve.core.axiom.AxiomFeature, m: eve.core.axiom.AxiomMode) =
        prefs.edit().putString("axiom_mode_${f.wire}", m.name).apply()

    /** Tavily 검색 키. API 키와 같은 방식으로 암호화. */
    var tavilyKey: String
        get() = prefs.getString("tavily_key", null)?.let { decrypt(it) }.orEmpty()
        set(v) = prefs.edit().putString("tavily_key", encrypt(v.trim())).apply()

    /** 장소가 있는 일정의 출발 알림. 기본 꺼짐, 위치 전송 안내를 보고 켜야 한다. */
    var departureEnabled: Boolean
        get() = prefs.getBoolean("departure", false)
        set(v) = prefs.edit().putBoolean("departure", v).apply()

    /** 아침 브리핑. 기본 꺼짐. */
    var briefEnabled: Boolean
        get() = prefs.getBoolean("brief", false)
        set(v) = prefs.edit().putBoolean("brief", v).apply()

    /** 아침 브리핑에 넣을 항목. 끈 것을 적어 두어, 나중에 생긴 항목은 켜진 채로 시작한다. */
    var briefParts: Set<eve.core.brief.BriefPart>
        get() = prefs.getStringSet("brief_off", emptySet())!!.let { off -> eve.core.brief.BriefPart.entries.filterTo(linkedSetOf()) { it.name !in off } }
        set(v) = prefs.edit().putStringSet("brief_off", eve.core.brief.BriefPart.entries.filter { it !in v }.mapTo(HashSet()) { it.name }).apply()

    /** 아침 브리핑을 마지막으로 보여 준 날(YYYY-MM-DD). */
    var briefShown: String?
        get() = prefs.getString("brief_shown", null)
        set(v) = prefs.edit().putString("brief_shown", v).apply()

    /** 정한 시각의 루틴을 마지막으로 물어본 때(epoch ms). */
    fun routineAsked(id: String): Long = prefs.getLong("routine_asked_$id", 0)
    fun setRoutineAsked(id: String, at: Long) = prefs.edit().putLong("routine_asked_$id", at).apply()

    /** 원신 연결과 마지막으로 본 값([eve.core.game.GenshinBook]). 로그인 쿠키가 들어 있어 암호화한다. */
    var genshin: String?
        get() = prefs.getString("genshin", null)?.let { decrypt(it) }
        set(v) = prefs.edit().putString("genshin", v?.let { encrypt(it) }).apply()

    /** 원신 알림 둘. 연결했을 때만 움직이므로 기본 켜짐. */
    var genshinDaily: Boolean
        get() = prefs.getBoolean("genshin_daily", true)
        set(v) = prefs.edit().putBoolean("genshin_daily", v).apply()

    var genshinDailyHour: Int
        get() = prefs.getInt("genshin_daily_hour", 21)
        set(v) = prefs.edit().putInt("genshin_daily_hour", v.coerceIn(18, 23)).apply()

    var genshinTransformer: Boolean
        get() = prefs.getBoolean("genshin_transformer", true)
        set(v) = prefs.edit().putBoolean("genshin_transformer", v).apply()

    /** 장 보는 마트(메뉴 추천). */
    var foodMarts: Set<eve.core.food.FoodMart>
        get() = prefs.getStringSet("food_marts", null)?.let { on -> eve.core.food.FoodMart.entries.filterTo(linkedSetOf()) { it.name in on } } ?: eve.core.food.FoodMart.DEFAULT
        set(v) = prefs.edit().putStringSet("food_marts", v.mapTo(HashSet()) { it.name }).apply()

    /** 요즘 추천한 메뉴([eve.core.food.FoodRecent]). */
    var foodRecent: String?
        get() = prefs.getString("food_recent", null)
        set(v) = prefs.edit().putString("food_recent", v).apply()

    /** 실버 팰리스 화면에서 기력 읽기. 화면을 찍으므로 기본 꺼짐. */
    var silverWatchEnabled: Boolean
        get() = prefs.getBoolean("silver_watch", false)
        set(v) = prefs.edit().putBoolean("silver_watch", v).apply()

    /** 배터리가 적을 때 절전을 물을지. */
    var batteryNapEnabled: Boolean
        get() = prefs.getBoolean("battery_nap", true)
        set(v) = prefs.edit().putBoolean("battery_nap", v).apply()

    var counter: Int
        get() = prefs.getInt("counter", 0)
        set(v) = prefs.edit().putInt("counter", v).apply()

    /** 화면 자를 카드로 맞춘 배율. */
    var rulerScale: Float
        get() = prefs.getFloat("ruler_scale", 1f)
        set(v) = prefs.edit().putFloat("ruler_scale", v).apply()

    /** 영상 보다 잠들면 끄기. */
    var dozeEnabled: Boolean
        get() = prefs.getBoolean("doze_off", false)
        set(v) = prefs.edit().putBoolean("doze_off", v).apply()

    /** 잠들어서 끈 마지막 한 건. 영상 제목이 들어 있어 암호화한다. */
    var dozeRecord: eve.core.doze.DozeRecord?
        get() = eve.core.doze.DozeRecord.decode(prefs.getString("doze_record", null)?.let(::unseal))
        set(v) = prefs.edit().putString("doze_record", v?.encode()?.let(::seal)).apply()

    /** 소리를 줄이기 전 볼륨. 되돌리면 -1. */
    var dozeVolume: Int
        get() = prefs.getInt("doze_volume", -1)
        set(v) = prefs.edit().putInt("doze_volume", v).apply()

    /** 지금 타고 가는 길. 앱이 죽어도 이어 깨우려고 적고, 끝나면 지운다. */
    var rideSave: eve.core.ride.RideSave?
        get() = eve.core.ride.RideSave.decode(prefs.getString("ride", null)?.let(::unseal))
        set(v) = prefs.edit().putString("ride", v?.encode()?.let(::seal)).apply()

    /** 지난번에 흔들림으로 센 역 수와 위치로 본 수("9,10"). */
    var rideCount: String?
        get() = prefs.getString("ride_count", null)
        set(v) = prefs.edit().putString("ride_count", v).apply()

    var napPhase: eve.core.power.NapPhase
        get() = prefs.getString("nap_phase", null)?.let { v -> eve.core.power.NapPhase.entries.firstOrNull { it.name == v } } ?: eve.core.power.NapPhase.AWAKE
        set(v) = prefs.edit().putString("nap_phase", v.name).apply()

    /** 마지막으로 본 기력([eve.core.game.SilverState]). */
    var silverEnergy: String?
        get() = prefs.getString("silver_energy", null)
        set(v) = prefs.edit().putString("silver_energy", v).apply()

    /** 이 폰에서 본 실버 팰리스의 패키지 이름. */
    var silverPackage: String?
        get() = prefs.getString("silver_package", null)
        set(v) = prefs.edit().putString("silver_package", v).apply()

    /** 약속에 몇 분 일찍 도착할지. */
    var departureBufferMin: Int
        get() = prefs.getInt("departure_buffer", 10)
        set(v) = prefs.edit().putInt("departure_buffer", v).apply()

    /** TMAP 앱 키(대중교통·장소 검색). API 키와 같은 방식으로 암호화. */
    var tmapKey: String
        get() = prefs.getString("tmap_key", null)?.let { decrypt(it) }.orEmpty()
        set(v) = prefs.edit().putString("tmap_key", encrypt(v.trim())).apply()

    var tmapDailyLimit: Int
        get() = prefs.getInt("tmap_limit", 10)
        set(v) = prefs.edit().putInt("tmap_limit", v).apply()

    /** 빌레가 일정을 넣을 캘린더. -1이면 자동(주 계정 캘린더). */
    var calendarId: Long
        get() = prefs.getLong("calendar_id", -1L)
        set(v) = prefs.edit().putLong("calendar_id", v).apply()

    /** 채팅 화면의 '빌레가 바꾼 일정' 카드를 마지막으로 확인한 시각. */
    var calendarSeenAt: Long
        get() = prefs.getLong("calendar_seen_at", 0L)
        set(v) = prefs.edit().putLong("calendar_seen_at", v).apply()

    /** 루틴 제안용 사용 기록 수집. 기본 꺼짐. */
    var usageLogEnabled: Boolean
        get() = prefs.getBoolean("usage_log", false)
        set(v) = prefs.edit().putBoolean("usage_log", v).apply()

    /** GitHub 읽기 전용 토큰(저장소가 비공개일 때 자동업데이트용). API 키와 같은 방식으로 암호화. */
    var githubToken: String
        get() = prefs.getString("gh_token", null)?.let { decrypt(it) }.orEmpty()
        set(v) = prefs.edit().putString("gh_token", encrypt(v.trim())).apply()

    var lastUpdateCheck: Long
        get() = prefs.getLong("last_update_check", 0L)
        set(v) = prefs.edit().putLong("last_update_check", v).apply()

    var assistantName: String
        get() = prefs.getString("name", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_NAME
        set(v) = prefs.edit().putString("name", v.trim()).apply()

    var wakeEnabled: Boolean
        get() = prefs.getBoolean("wake_enabled", false)
        set(v) = prefs.edit().putBoolean("wake_enabled", v).apply()

    var homeSsid: String?
        get() = prefs.getString("home_ssid", null)
        set(v) = prefs.edit().putString("home_ssid", v).apply()

    /** 이름 호출을 듣는 상황들. 집 밖(기존 동작)만 기본으로 켜져 있다. */
    var listenRules: ListenRules
        get() = ListenRules(
            away = prefs.getBoolean("listen_away", true),
            sleepHours = prefs.getInt("listen_sleep_h", 0),
            heavyUseHours = prefs.getInt("listen_use_h", 0),
            drop = prefs.getBoolean("listen_drop", false),
            charging = prefs.getBoolean("listen_charging", false),
            headset = prefs.getBoolean("listen_headset", false),
        )
        set(v) = prefs.edit()
            .putBoolean("listen_away", v.away)
            .putInt("listen_sleep_h", v.sleepHours)
            .putInt("listen_use_h", v.heavyUseHours)
            .putBoolean("listen_drop", v.drop)
            .putBoolean("listen_charging", v.charging)
            .putBoolean("listen_headset", v.headset)
            .apply()

    var wakeThreshold: Float
        // 0.90~0.95 강제 시절 저장값을 버리고 이전 기본값(0.70)으로 돌아가도록 키를 바꿈.
        get() = prefs.getFloat("wake_threshold_v1", 0.70f)
        set(v) = prefs.edit().putFloat("wake_threshold_v1", v).apply()

    /** 이름 호출 대화에서 답을 읽는 중에 이름을 부르면 멈추고 듣기. */
    var bargeInEnabled: Boolean
        get() = prefs.getBoolean("barge_in", true)
        set(v) = prefs.edit().putBoolean("barge_in", v).apply()

    var speakerThreshold: Float
        get() = prefs.getFloat("speaker_threshold", 0.45f)
        set(v) = prefs.edit().putFloat("speaker_threshold", v).apply()

    var styleEndings: List<String>
        get() = prefs.getString("style_endings", null)
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() } ?: DEFAULT_STYLE_ENDINGS
        set(v) = prefs.edit().putString("style_endings", v.joinToString(",")).apply()

    var screenAgentEnabled: Boolean
        get() = prefs.getBoolean("screen_agent", true)
        set(v) = prefs.edit().putBoolean("screen_agent", v).apply()

    var lockRulesEnabled: Boolean
        get() = prefs.getBoolean("lock_rules", true)
        set(v) = prefs.edit().putBoolean("lock_rules", v).apply()

    /** 통화 후 할 일 제안. 기본 꺼짐, 사용자가 동의해야 켜진다. */
    var callFollowUpEnabled: Boolean
        get() = prefs.getBoolean("call_followup", false)
        set(v) = prefs.edit().putBoolean("call_followup", v).apply()

    /** 여기(초, MediaStore DATE_ADDED)보다 나중에 생긴 통화녹음만 본다. 켤 때 지금으로 맞춰 과거 녹음은 안 건드림. */
    var callWatermark: Long
        get() = prefs.getLong("call_watermark", Long.MAX_VALUE)
        set(v) = prefs.edit().putLong("call_watermark", v).apply()

    /** 부재중 비상 안내 설정(JSON). 이름·번호가 들어 있어 암호화. */
    var missedRelay: String?
        get() = prefs.getString("missed_relay", null)?.let { decrypt(it) }
        set(v) = prefs.edit().putString("missed_relay", v?.let { encrypt(it) }).apply()

    /** 문자·카톡 알림을 보고 광고 차단·일정 등록을 제안. 기본 꺼짐. */
    var noticeAwareEnabled: Boolean
        get() = prefs.getBoolean("notice_aware", false)
        set(v) = prefs.edit().putBoolean("notice_aware", v).apply()

    /** 결제 문자 자동 기록을 켠 시각. 이보다 먼저 온 문자는 안 적는다. null이면 꺼짐. */
    var payLogSince: Long?
        get() = prefs.getLong("pay_log_since", 0).takeIf { it > 0 }
        set(v) = prefs.edit().putLong("pay_log_since", v ?: 0).apply()

    /** 결제 문자를 묻지 않고 적어도 된다고 한 보낸 사람. */
    var payLogSenders: Set<String>
        get() = prefs.getStringSet("pay_log_senders", null)?.toSet().orEmpty()
        set(v) = prefs.edit().putStringSet("pay_log_senders", v).apply()

    /** 보고 있는 화면에서 일정을 찾아 제안 + "이거 봐줘". 기본 꺼짐. */
    var screenAwareEnabled: Boolean
        get() = prefs.getBoolean("screen_aware", false)
        set(v) = prefs.edit().putBoolean("screen_aware", v).apply()

    /** 메신저 대화창에서 정해진 약속 찾기. 켜면 보이는 대화를 AI로 보낸다. */
    var chatAwareEnabled: Boolean
        get() = prefs.getBoolean("chat_aware", false)
        set(v) = prefs.edit().putBoolean("chat_aware", v).apply()

    /** 주문 화면에서 저장한 혜택 알려주기. 저장한 혜택이 있을 때만 화면을 읽고 폰 밖으로 안 보내서 기본 켜짐. */
    var perkAwareEnabled: Boolean
        get() = prefs.getBoolean("perk_aware", true)
        set(v) = prefs.edit().putBoolean("perk_aware", v).apply()

    /** 유튜브 광고 [건너뛰기] 자동으로 누르기. */
    var adSkipEnabled: Boolean
        get() = prefs.getBoolean("ad_skip", false)
        set(v) = prefs.edit().putBoolean("ad_skip", v).apply()

    /** 화면 인식이 보지 않을 앱(패키지명). */
    var awareExcludedApps: Set<String>
        get() = prefs.getString("aware_excluded", null)
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?: eve.core.aware.ScreenGuard.DEFAULT_EXCLUDED
        set(v) = prefs.edit().putString("aware_excluded", v.joinToString(",")).apply()

    /** 끝난 대화를 요약해 다음 대화에서 이어 말한다. 기본 켜짐. */
    var talkMemoryEnabled: Boolean
        get() = prefs.getBoolean("talk_memory", true)
        set(v) = prefs.edit().putBoolean("talk_memory", v).apply()

    /** 백업용으로 만든 키(복구 코드가 아니다). 없으면 백업을 켠 적이 없다. */
    var backupKey: String?
        get() = prefs.getString("backup_key", null)?.let { decrypt(it) }
        set(v) = prefs.edit().putString("backup_key", v?.let { encrypt(it) }).apply()

    var backupEnabled: Boolean
        get() = prefs.getBoolean("backup_enabled", false)
        set(v) = prefs.edit().putBoolean("backup_enabled", v).apply()

    /** 앞서 바꾼 값들이 디스크에 써졌는지 확인한다. */
    fun flush(): Boolean = prefs.edit().commit()

    /** 다른 민감 데이터도 API 키와 같은 키스토어 키로 암호화. */
    fun seal(plain: String): String = encrypt(plain)
    fun unseal(stored: String): String? = decrypt(stored)

    val isConfigured: Boolean get() = apiKey.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank()

    /** 예비 서비스(다른 회사)의 주소·모델·키. 셋 다 있어야 쓴다. */
    var spareUrl: String
        get() = prefs.getString("spare_url", null).orEmpty()
        set(v) = prefs.edit().putString("spare_url", v.trim()).apply()

    var spareModel: String
        get() = prefs.getString("spare_model", null).orEmpty()
        set(v) = prefs.edit().putString("spare_model", v.trim()).apply()

    var spareKey: String
        get() = prefs.getString("spare_key", null)?.let { decrypt(it) }.orEmpty()
        set(v) = prefs.edit().putString("spare_key", encrypt(v.trim())).apply()

    private val spareService get() = eve.core.BackupService.of(spareUrl, spareKey, spareModel)

    /** 요청 하나용 AI. 앱에서 AI를 부를 때는 이것과 [lightClient]만 쓴다(예비로 넘기는 것을 빠뜨리지 않게). */
    fun chatClient(effort: eve.core.ThinkingEffort = eve.core.ThinkingEffort.AUTO): eve.core.FallbackChatClient =
        eve.core.chatClientFor(baseUrl, apiKey, model, fallbackModel, effort = effort, service = spareService)

    /** 뒤에서 하는 가벼운 일용 AI. */
    fun lightClient(): eve.core.ChatClient =
        eve.core.lightClientFor(baseUrl, apiKey, model, fallbackModel, service = spareService)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = try {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_LEN))
        String(c.doFinal(bytes, IV_LEN, bytes.size - IV_LEN), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "eve_api_key"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_LEN = 12
    }
}
