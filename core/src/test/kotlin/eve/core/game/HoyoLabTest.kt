package eve.core.game

import eve.core.EveJson
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class HoyoLabTest {
    private val now = 1_800_000_000_000L
    private lateinit var web: MockWebServer
    private lateinit var lab: HoyoLab
    private val login = GenshinLogin("ltoken_v2=T; ltuid_v2=77; ltmid_v2=M", "812345678", "os_asia")

    @BeforeTest fun up() {
        web = MockWebServer().apply { start() }
        val base = web.url("").toString().trimEnd('/')
        lab = HoyoLab(OkHttpClient(), base, base) { now }
    }
    @AfterTest fun down() = web.shutdown()

    private fun reply(body: String, code: Int = 200) = web.enqueue(MockResponse().setResponseCode(code).setBody(body))
    private fun note(extra: String = "") = """{"current_resin":96,"max_resin":200,"resin_recovery_time":"49920","finished_task_num":2,"total_task_num":4,"is_extra_task_reward_received":false$extra}"""
    private fun state(json: String) = HoyoLab.state(EveJson.parseToJsonElement(json).jsonObject, now)

    @Test fun keepsOnlyWhatNotesNeed() {
        assertNull(HoyoCookie.pick(null))
        assertNull(HoyoCookie.pick("mi18nLang=ko-kr; ltuid_v2=77; ltoken_v2=; ltmid_v2=M"))
        assertEquals("ltoken_v2=T=1; ltuid_v2=77; ltmid_v2=M", HoyoCookie.pick("cookie_token_v2=SECRET; ltuid_v2=77; ltoken_v2=T=1; ltmid_v2=M; _ga=1"))
        assertEquals("ltoken=T; ltuid=7", HoyoCookie.pick("ltoken=T; ltuid=7"))
    }

    @Test fun loginIsNotPrintable() = assertFalse("T;" in GenshinBook(login).toString())

    @Test fun picksHighestGenshinCharacter() {
        reply("""{"retcode":0,"message":"OK","data":{"list":[
            {"game_id":6,"game_role_id":"1","region":"x","level":70},
            {"game_id":2,"game_role_id":"700000001","region":"os_euro","level":12},
            {"game_id":2,"game_role_id":"812345678","region":"os_asia","level":60}]}}""")
        assertEquals(HoyoResult.Ok(login), runBlocking { lab.findAccount(login.cookie) })
        assertEquals("77", web.takeRequest().requestUrl!!.queryParameter("uid"))
        reply("""{"retcode":0,"data":{"list":[]}}""")
        assertEquals(HoyoResult.NoAccount, runBlocking { lab.findAccount(login.cookie) })
    }

    @Test fun readsNotes() {
        reply("""{"retcode":0,"message":"OK","data":${note(""","transformer":{"obtained":true,"recovery_time":{"Day":0,"Hour":3,"Minute":0,"Second":0,"reached":false}}""")}}""")
        val s = assertIs<HoyoResult.Ok<GenshinState>>(runBlocking { lab.notes(login) }).value
        assertEquals(GenshinState(now, 96, 200, now + 49_920_000, 2, 4, false, now + 3 * 3_600_000), s)
        val q = web.takeRequest()
        assertEquals("/event/game_record/genshin/api/dailyNote?role_id=812345678&server=os_asia", q.path)
        assertEquals(login.cookie, q.getHeader("Cookie"))
        assertTrue(Regex("\\d+,[a-z]{6},[0-9a-f]{32}").matches(q.getHeader("ds")!!))
    }

    @Test fun transformerShapes() {
        fun t(x: String) = assertNotNull(state(note(""","transformer":$x"""))).transformerAt
        assertNull(assertNotNull(state(note())).transformerAt)
        assertNull(t("""{"obtained":false,"recovery_time":{"Day":0,"reached":false}}"""))
        assertEquals(now, t("""{"obtained":true,"recovery_time":{"Day":0,"Hour":0,"Minute":0,"Second":0,"reached":true}}"""))
        assertEquals(now + 6 * 86_400_000L, t("""{"obtained":true,"recovery_time":{"Day":6,"Hour":0,"Minute":0,"Second":0,"reached":false}}"""))
        assertTrue(t("""{"obtained":true,"recovery_time":{"Day":0,"Hour":0,"Minute":0,"Second":0,"reached":false}}""")!! > now)
    }

    @Test fun unknownIsNotZero() {
        assertNull(state("""{"current_resin":96}"""))
        assertNull(state(note().replace("\"finished_task_num\":2,", "")))
    }

    @Test fun tellsFailuresApart() {
        fun ask(body: String, code: Int = 200): HoyoResult<GenshinState> { reply(body, code); return runBlocking { lab.notes(login) } }
        assertEquals(HoyoResult.LoginNeeded, ask("""{"data":null,"message":"Please login","retcode":10001}"""))
        assertEquals(HoyoResult.NotesOff, ask("""{"data":null,"message":"","retcode":10102}"""))
        assertIs<HoyoResult.Failed>(ask("""{"data":null,"message":"","retcode":1034}"""))
        assertIs<HoyoResult.Failed>(ask("<html>"))
        assertIs<HoyoResult.Failed>(ask("[]"))
        assertIs<HoyoResult.Failed>(ask("""{"retcode":0,"data":{"list":3}}"""))
        assertIs<HoyoResult.Failed>(ask("", 500))
    }

    @Test fun cookieDoesNotFollowRedirects() {
        MockWebServer().use { other ->
            other.start()
            web.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/x")))
            assertIs<HoyoResult.Failed>(runBlocking { lab.notes(login) })
            assertEquals(0, other.requestCount)
        }
    }
}
