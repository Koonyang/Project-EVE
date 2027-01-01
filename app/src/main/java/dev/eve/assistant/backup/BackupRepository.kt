package dev.eve.assistant.backup

import android.util.Log
import dev.eve.assistant.EveApp
import dev.eve.assistant.data.TalkFile
import eve.core.axiom.AxiomClient
import eve.core.axiom.AxiomFeature
import eve.core.axiom.AxiomRejected
import eve.core.axiom.AxiomUnavailable
import eve.core.axiom.VaultItem
import eve.core.axiom.healthAfterWaking
import eve.core.backup.AutoFeature
import eve.core.backup.BackupCrypto
import eve.core.backup.BackupData
import eve.core.backup.BackupException
import eve.core.backup.BackupKey
import eve.core.backup.BackupState
import eve.core.backup.BackupStep
import eve.core.backup.RestorePoint
import eve.core.backup.nextBackupStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 풀어서 확인까지 끝난 백업. 아직 폰에는 아무것도 바꾸지 않았다. */
class OpenedBackup(val id: String, val data: BackupData, val key: BackupKey)

/** 암호화 백업과 되돌리기. 서버에는 암호문만 보내고, 복구 코드는 어디에도 저장하지 않는다. */
class BackupRepository(private val app: EveApp, private val phone: BackupSource, private val client: () -> AxiomClient) {
    private val settings = app.settings
    private val stateFile = TalkFile(app, settings, "backup_state.enc")
    private val pointFile = TalkFile(app, settings, "restore_point.enc")
    private val lock = Mutex()

    private val _state = MutableStateFlow(stateFile.read()?.let(BackupState::decode) ?: BackupState())
    val state: StateFlow<BackupState> = _state.asStateFlow()

    private fun update(f: (BackupState) -> BackupState) {
        _state.value = f(_state.value)
        stateFile.write(_state.value.encode())
    }

    private fun key(): BackupKey? = settings.backupKey?.let(BackupKey::decode)
    val hasKey: Boolean get() = key() != null

    /** 사용자가 눌렀을 때: 잠든 서버를 깨우고 백업을 지원하는지 본다. */
    private suspend fun awake(): AxiomClient {
        if (!settings.axiomConfigured) throw BackupException("엑시옴 주소와 키를 먼저 저장해 주세요.")
        app.axiom.resetBreaker()
        val c = client()
        if (AxiomFeature.BACKUP.wire !in c.healthAfterWaking().features) throw BackupException("엑시옴 서버가 아직 백업을 지원하지 않아요.")
        return c
    }

    suspend fun list(): List<VaultItem> = withContext(Dispatchers.IO) { awake().vaultList() }

    /** 새 복구 코드로 백업을 켜고 바로 올린다. 올리지 못해도 켜진 채로 두고 다음에 다시 한다. */
    suspend fun enable(code: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            settings.backupKey = BackupCrypto.deriveKey(code).encode()
            settings.backupEnabled = true
            update { it.copy(ownsVault = true, lastDigest = null) } // 새 코드로 열리는 백업이 생기게 다시 올린다
            upload(awake(), System.currentTimeMillis())
        }
    }

    suspend fun backupNow(): BackupStep = withContext(Dispatchers.IO) {
        lock.withLock { upload(awake(), System.currentTimeMillis()) }
    }

    /** 하루 한 번. 서버가 거절하면 이유를 남기고 다음 날 다시 한다. */
    suspend fun auto(now: Long) {
        if (!settings.backupEnabled || !_state.value.dueForAuto(now)) return
        withContext(Dispatchers.IO) {
            lock.withLock {
                try { upload(client(), now) } catch (e: AxiomRejected) { update { it.copy(checkedAt = now) } } catch (e: BackupException) { update { it.copy(checkedAt = now) } }
            }
        }
    }

    private suspend fun upload(c: AxiomClient, now: Long): BackupStep = try {
        val key = key() ?: throw BackupException("복구 코드를 먼저 만들어 주세요.")
        val data = phone.read()
        // 빈 기록장으로 백업을 올려 멀쩡한 예전 백업을 밀어내지 않는다.
        if (data.lifeLog == null) throw BackupException("생활 기록 파일을 열 수 없어 백업을 멈췄어요. 백업에서 되돌려 주세요.")
        if (data.perks == null) throw BackupException("혜택 지갑 파일을 열 수 없어 백업을 멈췄어요. 백업에서 되돌리거나 혜택 지갑에서 새로 시작해 주세요.")
        if (data.reports == null) throw BackupException("비교 레포트 파일이 깨져 백업을 멈췄어요. 백업에서 되돌리거나 비교 레포트에서 새로 시작해 주세요.")
        val json = data.encode()
        val digest = BackupCrypto.sha256(json.toByteArray())
        val step = nextBackupStep(_state.value, c.vaultList().map { it.id }, digest)
        when (step) {
            BackupStep.ASK -> update { it.copy(checkedAt = now, lastError = "예전 폰의 백업이 있어요. 되돌릴지 먼저 골라 주세요.") }
            BackupStep.SKIP -> update { it.copy(checkedAt = now, lastError = null) }
            BackupStep.UPLOAD -> {
                val saved = c.vaultPut(BackupCrypto.seal(key, json))
                update { BackupState(lastAt = now, lastId = saved.id, lastDigest = digest, checkedAt = now, ownsVault = true) }
            }
        }
        step
    } catch (e: Exception) {
        if (e is AxiomRejected || e is AxiomUnavailable || e is BackupException) update { it.copy(lastError = e.message) }
        throw e
    }

    /** 내려받아 풀고 형식까지 확인한다. 폰 데이터는 그대로다. */
    suspend fun open(id: String, code: String): OpenedBackup = withContext(Dispatchers.IO) {
        val (json, key) = BackupCrypto.open(client().vaultGet(id), code)
        OpenedBackup(id, BackupData.decode(json), key)
    }

    /** 폰 데이터를 백업으로 바꾸고, 다시 켤 기능을 돌려준다. 실패하면 원래대로 돌려놓고 던진다. */
    suspend fun restore(b: OpenedBackup): Set<AutoFeature> = withContext(Dispatchers.IO) {
        lock.withLock {
            val point = RestorePoint(System.currentTimeMillis(), applying = true, before = phone.read())
            if (!save(point)) throw BackupException("지금 상태를 보관하지 못해서 멈췄어요. 저장 공간을 확인해 주세요.")
            try {
                phone.write(b.data, enable = emptySet())
                check(save(point.copy(applying = false)))
            } catch (e: Exception) {
                Log.w(TAG, "restore failed: ${e.javaClass.simpleName}")
                throw BackupException(if (rollBack(point)) "되돌리지 못해서 원래 상태로 돌려놨어요."
                    else "되돌리지 못했어요. 앱을 다시 켜면 원래 상태로 돌려놓을게요.")
            }
            if (!hasKey) { settings.backupKey = b.key.encode(); settings.backupEnabled = true } // 같은 복구 코드로 이어서 백업
            update { it.copy(ownsVault = true, lastError = null) }
            b.data.enabled
        }
    }

    private fun save(p: RestorePoint): Boolean {
        pointFile.write(p.encode())
        return pointFile.read() == p.encode()
    }

    private fun rollBack(p: RestorePoint): Boolean = try {
        phone.write(p.before, enable = p.before.enabled)
        pointFile.write(null)
        pointFile.read() == null
    } catch (e: Exception) {
        Log.w(TAG, "rollback failed: ${e.javaClass.simpleName}")
        false
    }

    /** 앱이 시작될 때: 바꾸다 꺼졌으면 원래대로, 7일 지난 보관본은 지운다. */
    fun recover() {
        val p = point() ?: return
        if (p.applying) rollBack(p) else if (p.expired(System.currentTimeMillis())) pointFile.write(null)
    }

    private fun point(): RestorePoint? = pointFile.read()?.let(RestorePoint::decode)
    fun canUndo(): Boolean = point()?.let { !it.applying && !it.expired(System.currentTimeMillis()) } == true

    /** 되돌리기 취소: 되돌리기 직전의 폰 상태로. */
    suspend fun undo() = withContext(Dispatchers.IO) {
        lock.withLock {
            val p = point()?.takeIf { !it.expired(System.currentTimeMillis()) } ?: throw BackupException("취소할 수 있는 기간이 지났어요.")
            if (!save(p.copy(applying = true)) || !rollBack(p)) throw BackupException("취소하지 못했어요. 앱을 다시 켜 주세요.")
        }
    }

    /** "이 폰으로 새로 시작": 예전 백업을 당장 지우지는 않는다. */
    fun startFresh() = update { it.copy(ownsVault = true, lastError = null) }

    /** 서버의 백업을 모두 지우고 백업을 끈다(다음 날 다시 올라가지 않게). */
    suspend fun wipe() = withContext(Dispatchers.IO) {
        lock.withLock {
            client().deleteAll()
            settings.backupEnabled = false
            update { BackupState(ownsVault = true) }
        }
    }

    private companion object { const val TAG = "EveBackup" }
}
