package dev.eve.assistant

import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.backup.PhoneData
import dev.eve.assistant.data.LifeStore
import eve.core.Action
import eve.core.backup.BackupData
import eve.core.life.LifeBook
import eve.core.life.LifeKind
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LifeStoreTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val file = File(app.filesDir, "life_log.enc")
    private val bak = File(app.filesDir, "life_log.enc.bak")
    private fun open() = LifeStore(app, app.settings)
    private fun log(s: LifeStore, name: String) = s.run(Action.LogEntry(LifeKind.SPEND, name, "9천 원"))
    private fun names(s: LifeStore) = s.book.value?.entries?.map { it.name }

    @Before fun setUp() = FakeKeyStore.install()

    @Test fun survivesRestartAndIsEncrypted() {
        val s = open()
        log(s, "점심"); log(s, "택시")
        assertEquals(listOf("점심", "택시"), names(open()))
        assertFalse(file.readText().contains("점심"))
    }

    @Test fun failedSaveIsNotCalledSaved() {
        val s = open()
        log(s, "점심")
        val block = File(app.filesDir, "life_log.enc.tmp").apply { mkdirs() }
        File(block, "x").writeText("x")
        assertThrows(IOException::class.java) { log(s, "택시") }
        assertEquals(listOf("점심"), names(s))
        block.deleteRecursively()
        assertEquals(listOf("점심"), names(open()))
    }

    @Test fun brokenFileFallsBackThenStopsWriting() {
        val s = open()
        log(s, "점심"); log(s, "택시")
        file.writeText("깨짐")
        assertEquals(listOf("점심"), names(open()))
        file.writeText("깨짐"); bak.writeText("깨짐")
        val broken = open()
        assertNull(broken.book.value)
        assertThrows(IOException::class.java) { log(broken, "커피") }
        assertEquals("깨짐", file.readText())
        assertNull(names(open()))
        broken.replace(s.book.value!!) // 백업에서 되돌리면 다시 쓸 수 있다
        assertEquals(listOf("점심", "택시"), names(open()))
    }

    @Test fun wipingLeavesNoOldCopy() {
        val s = open()
        log(s, "점심")
        s.replace(LifeBook())
        assertFalse(bak.exists())
        assertEquals(emptyList<String>(), names(open()))
    }

    @Test fun backupCarriesRecordsAndOldBackupsKeepThem() {
        val phone = PhoneData(app)
        log(app.lifeLog, "점심")
        val saved = BackupData.decode(phone.read().encode())
        log(app.lifeLog, "택시")
        assertEquals(1, saved.lostEntries(app.lifeLog.book.value))
        phone.write(saved.copy(lifeLog = null), emptySet())
        assertEquals(listOf("점심", "택시"), names(app.lifeLog))
        phone.write(saved, emptySet())
        assertEquals(listOf("점심"), names(app.lifeLog))
        assertTrue(saved.summary().contains("생활 기록 1건"))
    }
}
