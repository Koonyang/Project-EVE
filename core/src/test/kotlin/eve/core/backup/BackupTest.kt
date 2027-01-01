package eve.core.backup

import eve.core.EveJson
import eve.core.call.RelayContact
import eve.core.life.LifeBook
import eve.core.life.LifeEntry
import eve.core.life.LifeKind
import eve.core.life.SpendCategory
import eve.core.memory.MemoryBook
import eve.core.memory.MemoryItem
import eve.core.memory.MemorySource
import eve.core.memory.MemoryTopic
import eve.core.routine.Routine
import java.nio.ByteBuffer
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

private const val CODE = "K7QM2XRP9TBDHW4NC8VF3YGA"
private val key by lazy { BackupCrypto.deriveKey(CODE, iterations = 100_000) }

fun sampleSettings() = BackupSettings(
    "https://ai.example/v1", "m", "", "", "AUTO", true, false, "EN", true, "빌레", "집", true, 0, 0, false, false, false,
    0.7f, 0.45f, listOf("해줘"), 10, 10, listOf("com.bank"), true,
)
fun sampleData() = BackupData(
    memory = MemoryBook(listOf(MemoryItem("1", MemoryTopic.PREFS, "매운 거 못 먹음 🌶", 1, 2, MemorySource.AXIOM, pinned = true))),
    routines = listOf(Routine("r", "출근", listOf("출근할게"), "com.bus", emptyList())),
    settings = sampleSettings(),
    relay = BackupRelay(listOf(RelayContact("엄마", "010-1"))),
    enabled = setOf(AutoFeature.WAKE),
)

class RecoveryCodeTest {
    @Test fun generatedCodesReadBack() {
        val codes = List(50) { RecoveryCode.generate() }
        assertEquals(50, codes.toSet().size)
        codes.forEach { assertEquals(it, RecoveryCode.parse(RecoveryCode.format(it).lowercase())) }
    }

    @Test fun confusingLettersAndSpacesAreFixed() {
        assertEquals("0110" + "A".repeat(20), RecoveryCode.parse(" oIl0-" + "a".repeat(20) + "\n"))
        assertNull(RecoveryCode.parse("U".repeat(24)))
        assertNull(RecoveryCode.parse(CODE.dropLast(1)))
        assertTrue(RecoveryCode.endsWith(CODE, " 3yga"))
        assertFalse(RecoveryCode.endsWith(CODE, "ga"))
    }
}

class BackupCryptoTest {
    @Test fun roundTripAndReusableKey() {
        val json = sampleData().encode()
        val sealed = BackupCrypto.seal(key, json)
        val (opened, again) = BackupCrypto.open(sealed, CODE)
        assertEquals(sampleData(), BackupData.decode(opened))
        assertContentEquals(key.secret, again.secret)
        assertContentEquals(key.secret, BackupKey.decode(key.encode())!!.secret)
        assertNotEquals(sealed.toList(), BackupCrypto.seal(key, json).toList())
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("com.bus"))
    }

    @Test fun wrongCodeAndAnyChangedPartFail() {
        val sealed = BackupCrypto.seal(key, "{}")
        assertFailsWith<BackupUnreadable> { BackupCrypto.open(sealed, CODE.reversed()) }
        for (i in listOf(0, 8, 10, 30, 37, sealed.size - 1)) {
            val bad = sealed.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertFailsWith<BackupUnreadable>("$i") { BackupCrypto.open(bad, CODE) }
        }
        for (n in listOf(0, 10, 37, 40, 52, 53, 54, sealed.size - 1)) assertFailsWith<BackupUnreadable> { BackupCrypto.open(sealed.copyOf(n), CODE) }
        assertFailsWith<BackupTooNew> { BackupCrypto.open(sealed.copyOf().also { it[4] = 2 }, CODE) }
    }

    @Test fun absurdIterationCountIsRefusedWithoutWork() {
        val sealed = BackupCrypto.seal(key, "{}")
        for (n in listOf(1, Int.MAX_VALUE, -1)) {
            ByteBuffer.wrap(sealed, 5, 4).putInt(n)
            assertFailsWith<BackupUnreadable> { BackupCrypto.open(sealed, CODE) }
        }
    }

    @Test fun decompressionBombStops() {
        val sealed = BackupCrypto.seal(key, " ".repeat(BackupCrypto.MAX_PLAIN + 1))
        assertTrue(sealed.size < 100_000)
        assertFailsWith<BackupException> { BackupCrypto.open(sealed, CODE) }
    }
}

class BackupDataTest {
    @Test fun brokenAndNewerDataAreToldApart() {
        assertFailsWith<BackupUnreadable> { BackupData.decode("{}") }
        assertFailsWith<BackupUnreadable> { BackupData.decode("""{"schema":1}""") }
        assertFailsWith<BackupTooNew> { BackupData.decode("""{"schema":6,"새것":1}""") }
    }

    /** 생활 기록이 생기기 전 백업도 열리고, 되돌려도 폰의 기록을 지우지 않게 null로 읽힌다. */
    @Test fun firstFormatStillOpens() {
        val old = sampleData().encode().replace("\"schema\":5", "\"schema\":1")
        val d = BackupData.decode(old)
        assertNull(d.lifeLog)
        val phone = LifeBook(listOf(LifeEntry("a", "2026-12-27", 1, LifeKind.SPEND, "점심", 9000.0, "원", SpendCategory.FOOD)))
        assertEquals(0, d.lostEntries(phone))
        assertEquals(1, d.copy(lifeLog = LifeBook()).lostEntries(phone))
        assertNull(d.perks)
        val perks = eve.core.perk.PerkBook(listOf(eve.core.perk.Perk("p", eve.core.perk.PerkKind.CARD, "카드", "5%")))
        assertEquals(0, d.lostPerks(perks))
        assertEquals(1, d.copy(perks = eve.core.perk.PerkBook()).lostPerks(perks))
        assertEquals(perks, BackupData.decode(d.copy(perks = perks).encode()).perks)
        assertNull(d.reports)
        val reports = eve.core.compare.ReportBook(listOf(eve.core.compare.CompareReport("r", 1, true, emptyList(), eve.core.compare.Side("버즈"), eve.core.compare.Side("에어팟"), emptyList(), "", false)))
        assertEquals(0, d.lostReports(reports))
        assertEquals(1, d.copy(reports = eve.core.compare.ReportBook()).lostReports(reports))
        assertEquals(reports, BackupData.decode(d.copy(reports = reports).encode()).reports)
        assertTrue("비교 레포트 1개" in d.copy(reports = reports).summary())
        assertEquals(phone, BackupData.decode(d.copy(lifeLog = phone).encode()).lifeLog)
    }

    /** 비밀 값이 담기는 칸을 실수로 늘리지 않게 이름을 확인한다. */
    @Test fun noSecretFields() {
        val names = EveJson.parseToJsonElement(EveJson.encodeToString(BackupSettings.serializer(), sampleSettings()))
            .let { it as kotlinx.serialization.json.JsonObject }.keys
        assertTrue(names.none { Regex("key|token|secret|password", RegexOption.IGNORE_CASE).containsMatchIn(it) }, "$names")
    }

    @Test fun nextStep() {
        val mine = BackupState(lastId = "a", lastDigest = "d", ownsVault = true)
        assertEquals(BackupStep.ASK, nextBackupStep(BackupState(), listOf("x"), "d"))
        assertEquals(BackupStep.UPLOAD, nextBackupStep(BackupState(), emptyList(), "d"))
        assertEquals(BackupStep.SKIP, nextBackupStep(mine, listOf("a"), "d"))
        assertEquals(BackupStep.UPLOAD, nextBackupStep(mine, listOf("a"), "e"))
        assertEquals(BackupStep.UPLOAD, nextBackupStep(mine, emptyList(), "d"))
    }

    @Test fun autoOnceADayAndRestorePointExpires() {
        val day = 24L * 3600 * 1000
        assertTrue(BackupState().dueForAuto(5))
        assertFalse(BackupState(checkedAt = 0).dueForAuto(day - 1))
        assertTrue(BackupState(checkedAt = 0).dueForAuto(day))
        assertTrue(BackupState(checkedAt = day).dueForAuto(0)) // 시계가 뒤로 감
        val p = RestorePoint(0, applying = false, before = sampleData())
        assertEquals(p, RestorePoint.decode(p.encode()))
        assertTrue(p.expired(7 * day + 1))
        assertFalse(p.copy(applying = true).expired(30 * day))
    }
}
