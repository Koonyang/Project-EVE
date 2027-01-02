package eve.core.game

import eve.core.EveJson
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** 로그인한 계정. 쿠키가 들어 있어 기록이나 오류 글에 찍히지 않게 한다. */
@Serializable
data class GenshinLogin(val cookie: String, val uid: String, val server: String) {
    override fun toString() = "GenshinLogin($server)"
}

/** HoYoLAB에 물은 결과. */
sealed interface HoyoResult<out T> {
    data class Ok<T>(val value: T) : HoyoResult<T>
    /** 로그인이 풀렸다. */
    data object LoginNeeded : HoyoResult<Nothing>
    /** HoYoLAB에서 실시간 메모를 꺼 두었다. */
    data object NotesOff : HoyoResult<Nothing>
    data object NoAccount : HoyoResult<Nothing>
    /** 인터넷·서버 문제나 처음 보는 답. */
    data class Failed(val why: String) : HoyoResult<Nothing>
}

/** 로그인 창의 쿠키에서 메모를 보는 데 필요한 것만 고른다. 나머지(선물 코드 등에 쓰는 것)는 가져오지 않는다. */
object HoyoCookie {
    private val V2 = listOf("ltoken_v2", "ltuid_v2", "ltmid_v2")
    private val V1 = listOf("ltoken", "ltuid")

    private fun read(raw: String) = raw.split(';').mapNotNull { p ->
        p.split('=', limit = 2).takeIf { it.size == 2 && it[1].isNotBlank() }?.let { it[0].trim() to it[1].trim() }
    }.toMap()

    /** 아직 로그인 전이면 null. */
    fun pick(raw: String?): String? {
        val all = read(raw ?: return null)
        val names = listOf(V2, V1).firstOrNull { set -> set.all { it in all } } ?: return null
        return names.joinToString("; ") { "$it=${all[it]}" }
    }

    internal fun userId(cookie: String): String? = read(cookie).let { it["ltuid_v2"] ?: it["ltuid"] }
}

/**
 * HoYoLAB이 안에서 쓰는 주소로 원신 실시간 메모를 본다(공개된 API가 아니다). 보기만 하고 아무것도 바꾸지 않는다.
 * 쿠키를 다른 곳으로 보내지 않게 다른 주소로 넘기는 답은 따라가지 않는다.
 */
class HoyoLab(
    http: OkHttpClient,
    private val record: String = "https://bbs-api-os.hoyolab.com",
    private val notes: String = "https://sg-public-api.hoyolab.com",
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** 계정에 묶인 원신 캐릭터. 여럿이면 모험 등급이 가장 높은 것. */
    suspend fun findAccount(cookie: String): HoyoResult<GenshinLogin> {
        val id = HoyoCookie.userId(cookie) ?: return HoyoResult.LoginNeeded
        return ask("$record/game_record/card/wapi/getGameRecordCard", mapOf("uid" to id), cookie) { d ->
            d["list"]?.jsonArray.orEmpty().map { it.jsonObject }.filter { it.int("game_id") == GENSHIN }
                .maxByOrNull { it.int("level") ?: 0 }
                ?.let { g -> GenshinLogin(cookie, g.str("game_role_id") ?: return@let null, g.str("region") ?: return@let null) }
                ?.let { HoyoResult.Ok(it) } ?: HoyoResult.NoAccount
        }
    }

    suspend fun notes(login: GenshinLogin): HoyoResult<GenshinState> =
        ask("$notes/event/game_record/genshin/api/dailyNote", mapOf("role_id" to login.uid, "server" to login.server), login.cookie) { d ->
            state(d, now())?.let { HoyoResult.Ok(it) } ?: HoyoResult.Failed("모르는 모양의 답")
        }

    private suspend fun <T> ask(url: String, query: Map<String, String>, cookie: String, read: (JsonObject) -> HoyoResult<T>): HoyoResult<T> = withContext(Dispatchers.IO) {
        try {
            val u = url.toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val req = Request.Builder().url(u).header("Cookie", cookie).header("x-rpc-app_version", "1.5.0")
                .header("x-rpc-client_type", "5").header("x-rpc-language", "ko-kr").header("ds", sign(now() / 1000, nonce())).build()
            http.newCall(req).execute().use { r ->
                if (r.code == 401) return@use HoyoResult.LoginNeeded
                if (!r.isSuccessful) return@use HoyoResult.Failed("서버 오류 ${r.code}")
                val o = EveJson.parseToJsonElement(r.body!!.string()).jsonObject
                when (val code = o.int("retcode")) {
                    0 -> (o["data"] as? JsonObject)?.let(read) ?: HoyoResult.Failed("빈 답")
                    in LOGIN_CODES -> HoyoResult.LoginNeeded
                    NOTES_OFF -> HoyoResult.NotesOff
                    NO_ACCOUNT -> HoyoResult.NoAccount
                    in HUMAN_CHECK -> HoyoResult.Failed("HoYoLAB이 사람인지 확인하려고 막음")
                    else -> HoyoResult.Failed("HoYoLAB 오류 $code")
                }
            }
        } catch (e: java.io.IOException) {
            HoyoResult.Failed("연결 안 됨")
        } catch (e: IllegalArgumentException) { // JSON이 아니거나 모양이 다름
            HoyoResult.Failed("모르는 모양의 답")
        }
    }

    companion object {
        private const val GENSHIN = 2
        private const val NOTES_OFF = 10102
        private const val NO_ACCOUNT = -10002
        private val LOGIN_CODES = setOf(-100, 10001, 10103)
        private val HUMAN_CHECK = setOf(1034, 5003, 10035, 10041)
        /** HoYoLAB 웹이 요청에 붙이는 서명용 글자. 웹 코드에 들어 있는 공개된 값이고 계정 비밀이 아니다. */
        private const val SALT = "6s25p5ox5y14umn1p61aqyyvbvvl3lrt"
        /** 변환기 남은 시간이 0으로 오는데 아직이라고 할 때 다시 볼 때까지. */
        private const val SOON_MS = 10 * 60_000L

        private fun nonce() = (1..6).map { ('a'..'z').random() }.joinToString("")
        internal fun sign(t: Long, r: String): String =
            "$t,$r," + MessageDigest.getInstance("MD5").digest("salt=$SALT&t=$t&r=$r".toByteArray()).joinToString("") { "%02x".format(it) }

        private fun JsonObject.prim(k: String) = this[k] as? JsonPrimitive
        private fun JsonObject.int(k: String) = prim(k)?.intOrNull
        private fun JsonObject.str(k: String) = prim(k)?.contentOrNull?.ifBlank { null }

        /** 레진이나 일퀘를 못 읽으면 null. 모르는 것을 0으로 치지 않는다. */
        internal fun state(d: JsonObject, now: Long): GenshinState? {
            val resin = d.int("current_resin") ?: return null
            val max = d.int("max_resin")?.takeIf { it > 0 } ?: return null
            val left = d.prim("resin_recovery_time")?.longOrNull ?: return null
            val done = d.int("finished_task_num") ?: return null
            val total = d.int("total_task_num") ?: return null
            val taken = d.prim("is_extra_task_reward_received")?.booleanOrNull ?: return null
            return GenshinState(now, resin, max, now + left * 1000, done, total, taken, (d["transformer"] as? JsonObject)?.let { transformer(it, now) })
        }

        private fun transformer(t: JsonObject, now: Long): Long? {
            if (t.prim("obtained")?.booleanOrNull != true) return null
            val r = t["recovery_time"] as? JsonObject ?: return null
            if (r.prim("reached")?.booleanOrNull == true) return now
            val sec = (r.int("Day") ?: 0) * 86_400L + (r.int("Hour") ?: 0) * 3_600L + (r.int("Minute") ?: 0) * 60L + (r.int("Second") ?: 0)
            return now + (sec * 1000).coerceAtLeast(SOON_MS)
        }
    }
}
