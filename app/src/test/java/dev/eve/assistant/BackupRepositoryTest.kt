package dev.eve.assistant

import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.backup.BackupRepository
import dev.eve.assistant.backup.BackupSource
import dev.eve.assistant.backup.PhoneData
import dev.eve.assistant.data.MemoryStore
import dev.eve.assistant.data.TalkFile
import eve.core.axiom.AxiomClient
import eve.core.axiom.AxiomHealth
import eve.core.axiom.AxiomNeedsEveKey
import eve.core.axiom.NoopAxiomClient
import eve.core.axiom.VaultItem
import eve.core.backup.AutoFeature
import eve.core.backup.BackupCrypto
import eve.core.backup.BackupData
import eve.core.backup.BackupException
import eve.core.backup.BackupStep
import eve.core.backup.RestorePoint
import eve.core.call.RelayContact
import eve.core.routine.Routine
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val CODE = "K7QM2XRP9TBDHW4NC8VF3YGA"

@RunWith(RobolectricTestRunner::class)
class BackupRepositoryTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()

    private class Vault : AxiomClient by NoopAxiomClient {
        val items = linkedMapOf<String, ByteArray>()
        var wrongKey = false
        override suspend fun health() = AxiomHealth("1", setOf("backup"))
        override suspend fun vaultPut(sealed: ByteArray): VaultItem {
            val id = "b${items.size}"
            items[id] = sealed
            return VaultItem(id, sealed.size.toLong(), "2026-12-27T03:10:00Z")
        }
        override suspend fun vaultList(): List<VaultItem> {
            if (wrongKey) throw AxiomNeedsEveKey()
            return items.map { VaultItem(it.key, it.value.size.toLong(), "2026-12-27T03:10:00Z") }.reversed()
        }
        override suspend fun vaultGet(id: String) = items.getValue(id)
        override suspend fun deleteAll() = items.clear()
    }

    /** 진짜 폰 데이터에 쓰되, 정한 횟수째 쓰기에서 다 바꾼 뒤 실패한다. */
    private class Flaky(private val real: BackupSource, private val failAt: Set<Int>) : BackupSource by real {
        var writes = 0
        override fun write(data: BackupData, enable: Set<AutoFeature>) {
            real.write(data, enable)
            if (++writes in failAt) throw IOException("디스크 가득")
        }
    }

    private val vault = Vault()
    private val phone = PhoneData(app)
    private fun repo(source: BackupSource = phone) = BackupRepository(app, source) { vault }

    @Before fun setUp() {
        FakeKeyStore.install()
        app.settings.axiomUrl = "https://x/mcp"
        app.settings.axiomKey = "k"
        app.settings.apiKey = "sk-secret"
        fill("매운 거 못 먹음", "출근")
        app.settings.adSkipEnabled = true
        app.missedRelay.update { it.copy(enabled = true, watched = listOf(RelayContact("엄마", "010-1111-2222"))) }
    }

    private fun fill(memory: String, routine: String) {
        app.controller.memory.clear()
        app.controller.memory.add(memory)
        app.routines.replaceAll(listOf(Routine("r", routine, listOf(routine), "com.bus", emptyList())))
        app.settings.assistantName = routine
    }

    private fun assertPhone(memory: String, routine: String) {
        assertEquals(listOf(memory), app.controller.memory.book.value.items.map { it.text })
        assertEquals(listOf(memory), MemoryStore(app).book.value.items.map { it.text }) // 디스크에도
        assertEquals(listOf(routine), app.routines.routines.value.map { it.name })
        assertEquals(routine, app.settings.assistantName)
    }

    @Test fun restoresEverythingWithAutoFeaturesOffThenUndoes() = runBlocking<Unit> {
        val r = repo()
        r.enable(CODE)
        assertFalse(phone.read().encode().contains("sk-secret"))
        fill("다른 기억", "퇴근")

        val back = r.restore(r.open("b0", CODE))
        assertPhone("매운 거 못 먹음", "출근")
        assertTrue(AutoFeature.AD_SKIP in back && AutoFeature.MISSED_RELAY in back)
        assertEquals(emptySet<AutoFeature>(), phone.read().enabled)
        assertEquals("엄마", app.missedRelay.get().watched.single().name)

        assertTrue(r.canUndo())
        val before = System.currentTimeMillis()
        r.undo()
        assertPhone("다른 기억", "퇴근")
        assertTrue(app.settings.adSkipEnabled && app.missedRelay.get().enabled)
        assertTrue(app.missedRelay.get().since >= before) // 꺼져 있던 사이의 부재중에는 문자를 안 보낸다
        assertFalse(r.canUndo())
    }

    @Test fun failedRestorePutsEverythingBack() = runBlocking<Unit> {
        repo().enable(CODE)
        fill("다른 기억", "퇴근")
        val r = repo(Flaky(phone, setOf(1)))
        val opened = r.open("b0", CODE)
        assertThrows(BackupException::class.java) { runBlocking { r.restore(opened) } }
        assertPhone("다른 기억", "퇴근")
        assertTrue(app.settings.adSkipEnabled)
        assertFalse(r.canUndo())
    }

    @Test fun nextLaunchFinishesAnInterruptedRestore() = runBlocking<Unit> {
        repo().enable(CODE)
        fill("다른 기억", "퇴근")
        val r = repo(Flaky(phone, setOf(1, 2)))
        val opened = r.open("b0", CODE)
        assertThrows(BackupException::class.java) { runBlocking { r.restore(opened) } }
        fill("반쯤 바뀜", "반쯤")
        repo().recover()
        assertPhone("다른 기억", "퇴근")
    }

    @Test fun wrongCodeChangesNothing() = runBlocking<Unit> {
        val r = repo()
        r.enable(CODE)
        assertThrows(BackupException::class.java) { runBlocking { r.open("b0", CODE.reversed()) } }
        assertPhone("매운 거 못 먹음", "출근")
        assertFalse(r.canUndo())
    }

    @Test fun newPhoneAsksFirstAndUnchangedDataIsNotUploaded() = runBlocking<Unit> {
        vault.items["old"] = BackupCrypto.seal(BackupCrypto.deriveKey(CODE), phone.read().encode())
        app.settings.backupKey = BackupCrypto.deriveKey(CODE).encode()
        app.settings.backupEnabled = true
        val r = repo()
        r.auto(1)
        assertEquals(setOf("old"), vault.items.keys)
        assertEquals(BackupStep.ASK, r.backupNow())
        r.startFresh()
        assertEquals(BackupStep.UPLOAD, r.backupNow())
        assertEquals(BackupStep.SKIP, r.backupNow())
        app.controller.memory.add("새로운 기억")
        assertEquals(BackupStep.UPLOAD, repo().backupNow()) // 상태는 앱을 다시 켜도 남는다
        assertEquals(3, vault.items.size)
    }

    @Test fun restoringOnANewPhoneKeepsUsingTheSameCode() = runBlocking<Unit> {
        vault.items["old"] = BackupCrypto.seal(BackupCrypto.deriveKey(CODE), phone.read().encode())
        val r = repo()
        r.restore(r.open("old", CODE))
        assertTrue(app.settings.backupEnabled)
        assertEquals(BackupStep.UPLOAD, r.backupNow())
        r.open(vault.items.keys.last(), CODE)
    }

    @Test fun oldKeyIsExplainedAndWipeTurnsBackupOff() = runBlocking<Unit> {
        val r = repo()
        r.enable(CODE)
        vault.wrongKey = true
        r.auto(System.currentTimeMillis() + 2 * 24 * 3600 * 1000L)
        assertTrue(r.state.value.lastError!!.contains("빌레 전용 키"))
        vault.wrongKey = false
        r.wipe()
        assertTrue(vault.items.isEmpty())
        assertFalse(app.settings.backupEnabled)
        assertNull(r.state.value.lastId)
    }

    @Test fun oldRestorePointIsRemovedAfterSevenDays() {
        val file = TalkFile(app, app.settings, "restore_point.enc")
        file.write(RestorePoint(0, applying = false, before = phone.read()).encode())
        repo().recover()
        assertNull(file.read())
    }

    private fun reports() = app.compare.store.book.value.reports.map { it.id }

    @Test fun reportsComeBackAndOldBackupsLeaveThemAlone() = runBlocking<Unit> {
        app.compare.store.replace(eve.core.compare.ReportBook(listOf(compareReport("one"))))
        val r = repo()
        r.enable(CODE)
        app.compare.store.replace(eve.core.compare.ReportBook(listOf(compareReport("two"))))
        r.restore(r.open("b0", CODE))
        assertEquals(listOf("one"), reports())
        r.undo()
        assertEquals(listOf("two"), reports())
        phone.write(phone.read().copy(reports = null), emptySet())
        assertEquals(listOf("two"), reports())
    }

    /** 레포트 파일이 깨진 채로는 빈 목록을 올리지 않는다. 되돌리거나 새로 시작하면 다시 올린다. */
    @Test fun brokenReportsStopTheBackup() = runBlocking<Unit> {
        val bad = java.io.File(app.filesDir, "compare.bad")
        bad.writeText("깨짐")
        try {
            val broken = object : BackupSource by phone { override fun read() = phone.read().copy(reports = dev.eve.assistant.data.CompareStore(app, app.settings).backup()) }
            val r = repo(broken)
            assertThrows(BackupException::class.java) { runBlocking { r.enable(CODE) } }
            assertTrue(vault.items.isEmpty())
            assertTrue("비교 레포트" in r.state.value.lastError!!)
            dev.eve.assistant.data.CompareStore(app, app.settings).startOver()
            assertFalse(bad.exists())
            assertEquals(BackupStep.UPLOAD, r.backupNow())
        } finally { bad.delete() }
    }
}
