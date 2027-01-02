package eve.core.game

import eve.core.EveJson
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.serialization.Serializable

/** 마지막으로 본 원신 메모. 시각은 모두 epoch ms. [transformerAt]이 [at]보다 늦지 않으면 쓸 수 있는 것, 변환기가 없으면 null. */
@Serializable
data class GenshinState(
    val at: Long, val resin: Int, val maxResin: Int, val fullAt: Long,
    val done: Int, val total: Int, val rewardTaken: Boolean, val transformerAt: Long? = null,
) {
    /** 시간이 흐른 만큼 더한 레진(8분에 1). 그 사이 쓴 것은 모른다. */
    fun resinAt(now: Long): Int = when {
        resin >= maxResin -> resin
        now >= fullAt -> maxResin
        else -> (maxResin - ((fullAt - now + RESIN_MS - 1) / RESIN_MS).toInt()).coerceIn(resin, maxResin)
    }

    fun transformerReady(now: Long) = transformerAt != null && transformerAt <= now

    private companion object { const val RESIN_MS = 8 * 60_000L }
}

@Serializable
data class GenshinBook(
    val login: GenshinLogin? = null,
    val state: GenshinState? = null,
    /** 로그인이 풀렸다. 다시 로그인할 때까지 저절로 묻지 않는다. */
    val lost: Boolean = false,
    /** 이번에 끝난 변환기 쿨타임을 이미 알렸다. */
    val transformerTold: Boolean = false,
    /** 일퀘를 마지막으로 확인한 게임 날짜. */
    val checkedDay: String? = null,
    /** 알림 때 조회에 잇따라 실패한 횟수와 다시 해 볼 시각. */
    val tries: Int = 0,
    val retryAt: Long? = null,
) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String?): GenshinBook =
            text?.let { runCatching { EveJson.decodeFromString(serializer(), it) }.getOrNull() } ?: GenshinBook()

        /** 막 연결했다. 이미 끝나 있던 변환기는 설정 화면에서 보이므로 따로 알리지 않는다. */
        fun connected(login: GenshinLogin, state: GenshinState) = GenshinBook(login, state, transformerTold = state.transformerReady(state.at))
    }

    /** 새로 본 결과를 적는다. 실패했으면 마지막 값을 그대로 둔다. */
    fun absorb(r: HoyoResult<GenshinState>): GenshinBook = when (r) {
        is HoyoResult.Ok -> copy(state = r.value, lost = false, transformerTold = transformerTold && r.value.transformerReady(r.value.at))
        HoyoResult.LoginNeeded -> copy(lost = true)
        else -> this
    }

    /** 변환기를 쓸 수 있다고 화면이나 말로 알렸다. */
    fun told(now: Long) = if (state?.transformerReady(now) == true) copy(transformerTold = true) else this
}

/** @param briefTells 아침 브리핑이 변환기를 알려 주는지. 그러면 새벽에 끝난 것은 따로 알리지 않는다. */
data class GenshinPrefs(val daily: Boolean, val dailyHour: Int, val transformer: Boolean, val briefTells: Boolean)

enum class GenshinNews { DAILY, TRANSFORMER, LOGIN }
data class GenshinNotice(val kind: GenshinNews, val title: String, val text: String)

/** 일퀘와 변환기 알림: 언제 깨어나고 무엇을 알릴지. */
object GenshinAlerts {
    private const val TRIES = 3
    private const val RETRY_MS = 20 * 60_000L
    private const val LATER_MS = 6 * 3_600_000L
    private const val MORNING = 8

    /** 일퀘가 바뀌는 날. 서버 시각 새벽 4시(아시아 서버는 한국 시각 5시)에 바뀐다. */
    fun gameDay(server: String, at: Long): LocalDate {
        val zone = ZoneOffset.ofHours(when (server) { "os_usa" -> -5; "os_euro" -> 1; else -> 8 })
        return Instant.ofEpochMilli(at).atOffset(zone).minusHours(4).toLocalDate()
    }

    private fun local(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
    private fun ms(t: LocalDateTime, zone: ZoneId) = t.atZone(zone).toInstant().toEpochMilli()
    private fun night(ms: Long, zone: ZoneId) = local(ms, zone).hour < 5

    private fun dailyAt(b: GenshinBook, p: GenshinPrefs, now: Long, zone: ZoneId): Long? {
        if (!p.daily) return null
        val today = ms(local(now, zone).toLocalDate().atTime(p.dailyHour, 0), zone)
        return if (b.checkedDay != gameDay(b.login!!.server, today).toString()) today
        else ms(local(now, zone).toLocalDate().plusDays(1).atTime(p.dailyHour, 0), zone)
    }

    private fun transformerAt(b: GenshinBook, p: GenshinPrefs, zone: ZoneId): Long? {
        val at = b.state?.transformerAt ?: return null
        return when {
            !p.transformer || b.transformerTold -> null
            !night(at, zone) -> at
            p.briefTells -> null
            else -> ms(local(at, zone).toLocalDate().atTime(MORNING, 0), zone)
        }
    }

    /** 다음에 깨어날 때. 지났으면 바로. 할 일이 없으면 null. */
    fun next(b: GenshinBook, p: GenshinPrefs, now: Long, zone: ZoneId): Long? {
        if (b.login == null || b.lost) return null
        val at = listOfNotNull(dailyAt(b, p, now, zone), transformerAt(b, p, zone)).minOrNull() ?: return null
        return maxOf(at, b.retryAt ?: at)
    }

    /** 깨어나 물어본 결과로 무엇을 알릴지. 모르는 것을 안 했다고 하지 않는다. */
    fun tick(b: GenshinBook, p: GenshinPrefs, r: HoyoResult<GenshinState>, now: Long, zone: ZoneId): Pair<GenshinBook, List<GenshinNotice>> {
        val login = b.login ?: return b to emptyList()
        val daily = dailyAt(b, p, now, zone).let { it != null && it <= now }
        val day = gameDay(login.server, now).toString()
        val seen = b.absorb(r)
        if (r is HoyoResult.LoginNeeded) return seen to if (b.lost) emptyList() else
            listOf(GenshinNotice(GenshinNews.LOGIN, "HoYoLAB에 다시 로그인해 주세요", "로그인이 풀려서 원신 레진·일퀘·변환기를 볼 수 없어요. 설정 → 원신에서 다시 로그인하면 돼요."))
        if (r !is HoyoResult.Ok) {
            if (b.tries + 1 < TRIES) return seen.copy(tries = b.tries + 1, retryAt = now + RETRY_MS) to emptyList()
            return seen.copy(tries = 0, retryAt = now + LATER_MS, checkedDay = if (daily) day else b.checkedDay) to emptyList()
        }
        val s = r.value
        var out = seen.copy(tries = 0, retryAt = null)
        val news = mutableListOf<GenshinNotice>()
        if (daily) {
            out = out.copy(checkedDay = day)
            if (!s.rewardTaken) news += if (s.done < s.total) GenshinNotice(GenshinNews.DAILY, "원신 일퀘 ${s.done}/${s.total} 했어요", "${s.total - s.done}개 남았어요.")
            else GenshinNotice(GenshinNews.DAILY, "원신 일퀘 보상을 안 받았어요", "일퀘는 다 했어요. 캐서린에게 추가 보상을 받으세요.")
        }
        if (s.transformerReady(now) && !out.transformerTold) {
            out = out.copy(transformerTold = true)
            val ended = b.state?.transformerAt?.takeIf { it <= now } ?: now
            if (p.transformer && !(p.briefTells && night(ended, zone))) news += GenshinNotice(GenshinNews.TRANSFORMER, "원신 변환기 쓸 수 있어요", "쿨타임이 끝났어요.")
        }
        return out to news
    }
}

/** 브리핑 맨 위에 놓이는 게임 한 덩이. */
data class GameBrief(val head: String, val lines: List<String>)

object GenshinText {
    private val TIME = DateTimeFormatter.ofPattern("H:mm")
    private val DATE = DateTimeFormatter.ofPattern("M/d")
    const val LOST = "HoYoLAB 로그인이 풀렸어요. 설정 → 원신에서 다시 로그인해 주세요"
    const val OFF = "원신이 연결돼 있지 않아요. 설정 → 원신에서 HoYoLAB에 로그인해 주세요."

    private fun clock(ms: Long, now: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone); val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (ChronoUnit.DAYS.between(today, t.toLocalDate())) { 0L -> ""; 1L -> "내일 "; -1L -> "어제 "; else -> t.format(DATE) + " " } + t.format(TIME)
    }

    private fun resin(s: GenshinState, now: Long, zone: ZoneId): String {
        val n = s.resinAt(now)
        return "레진 $n/${s.maxResin} · " + if (n >= s.maxResin) "꽉 참" else "${clock(s.fullAt, now, zone)}에 꽉 참"
    }

    /** 하루 넘게 남으면 HoYoLAB이 날짜만 주므로 시각을 적지 않는다. */
    private fun transformer(s: GenshinState, now: Long, zone: ZoneId): String? = s.transformerAt?.let { at ->
        when {
            at <= now -> "변환기 쓸 수 있음"
            at - now >= 86_400_000L -> "변환기 ${(at - now) / 86_400_000L}일쯤 뒤"
            else -> "변환기 ${clock(at, now, zone)}쯤"
        }
    }

    /** 방금 본 값이 아니면 언제 본 값인지 적는다. */
    private fun old(s: GenshinState, now: Long, zone: ZoneId) = if (now - s.at > 5 * 60_000L) "${clock(s.at, now, zone)}에 본 값 기준" else null

    /** 연결하지 않았거나 본 적이 없으면 null. 일퀘는 아침에 늘 0이라 넣지 않는다. */
    fun brief(b: GenshinBook, now: Long, zone: ZoneId): GameBrief? {
        val s = b.state?.takeIf { b.login != null } ?: return null
        return GameBrief("원신 " + resin(s, now, zone), listOfNotNull(
            transformer(s, now, zone)?.takeIf { s.transformerReady(now) }, old(s, now, zone), LOST.takeIf { b.lost },
        ))
    }

    /** 말로 물었을 때와 설정 화면. */
    fun status(b: GenshinBook, now: Long, zone: ZoneId): String {
        val login = b.login ?: return OFF
        val s = b.state ?: return if (b.lost) "$LOST." else "원신 정보를 아직 못 가져왔어요."
        val daily = when {
            GenshinAlerts.gameDay(login.server, s.at) != GenshinAlerts.gameDay(login.server, now) -> "일퀘 오늘 것은 아직 못 봄"
            s.rewardTaken -> "일퀘 다 하고 보상도 받음"
            s.done < s.total -> "일퀘 ${s.done}/${s.total} 함"
            else -> "일퀘 ${s.done}/${s.total} 함, 추가 보상은 안 받음"
        }
        return listOfNotNull(resin(s, now, zone), daily, transformer(s, now, zone) ?: "변환기 없음", old(s, now, zone), LOST.takeIf { b.lost }).joinToString("\n")
    }

    fun why(r: HoyoResult<*>): String = when (r) {
        is HoyoResult.Ok -> ""
        HoyoResult.LoginNeeded -> "로그인이 확인되지 않았어요. 다시 로그인해 주세요."
        HoyoResult.NotesOff -> "HoYoLAB에서 실시간 메모가 꺼져 있어요. HoYoLAB 앱의 원신 전적 설정에서 '실시간 메모'를 켜 주세요."
        HoyoResult.NoAccount -> "이 HoYoLAB 계정에서 원신 캐릭터를 못 찾았어요. 원신과 이어진 계정으로 로그인해 주세요."
        is HoyoResult.Failed -> "가져오지 못했어요: ${r.why}"
    }
}
