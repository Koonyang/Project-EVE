package dev.eve.assistant.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import dev.eve.assistant.BuildConfig
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.data.SecureSettings
import eve.core.routine.flatten
import eve.core.update.BlockerGate
import eve.core.update.GitHubUpdater
import eve.core.update.InstallDialog
import eve.core.update.UpdateCandidate
import eve.core.update.UpdateCheck
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    /** [stopped]: 설치 창이 그냥 닫혔다. 취소했는지 자동 차단이 막았는지 몰라 끄러 가는 길을 같이 보여 준다. */
    data class Available(val c: UpdateCandidate, val stopped: Boolean = false) : UpdateUi
    data object Downloading : UpdateUi
    data class Error(val message: String) : UpdateUi
}

/** 새 빌드 확인 → 다운로드 → 시스템 설치 화면. 설치 버튼은 사용자가 누른다. */
class AppUpdater(context: Context, private val settings: SecureSettings) {
    private val ctx = context.applicationContext
    private val _state = MutableStateFlow<UpdateUi>(UpdateUi.Idle)
    val state: StateFlow<UpdateUi> = _state.asStateFlow()

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val WATCH_MS = 400L
        const val WATCH_TIMES = 20
    }

    /** 화면이 사라져도 확인·설치가 중간에 끊겨 상태가 멈추지 않도록 앱 수준 스코프에서 실행. */
    private val scope = MainScope()

    fun requestCheck(manual: Boolean) { scope.launch { check(manual) } }

    private val gate = BlockerGate()

    /** 삼성 자동 차단이 켜져 있으면 받기 전에 그 화면부터 연다. 끄고 돌아오면 [onReturn]이 이어간다. */
    fun requestInstall() {
        if (_state.value !is UpdateUi.Available) return
        if (gate.onInstall(AutoBlocker.isOn(ctx), SystemClock.elapsedRealtime())) openBlocker()
        else scope.launch { install() }
    }

    /** 앱 화면이 다시 앞에 옴. */
    fun onReturn() {
        if (gate.onReturn(AutoBlocker.isOn(ctx), SystemClock.elapsedRealtime())) scope.launch { install() }
    }

    /** 시스템이 설치를 막음. 자동 차단 화면으로 보냈으면 true. */
    fun onBlocked(): Boolean {
        if (!AutoBlocker.exists(ctx) || !gate.onBlocked(AutoBlocker.isOn(ctx), SystemClock.elapsedRealtime())) return false
        openBlocker()
        return true
    }

    /** 설치 창이 닫힘. 자동 차단이 막아도 '취소됨'으로 올 수 있다. */
    fun onAborted() {
        if (!AutoBlocker.exists(ctx) || AutoBlocker.isOn(ctx) == false) return
        if (AutoBlocker.isOn(ctx) == true && onBlocked()) return
        (_state.value as? UpdateUi.Available)?.let { _state.value = it.copy(stopped = true) }
    }

    /** 사람이 직접 자동 차단 화면으로 가겠다고 함. 돌아오면 설치를 이어간다. */
    fun goToBlocker() {
        gate.onInstall(on = true, now = SystemClock.elapsedRealtime())
        openBlocker()
    }

    /** 방금 연 설치 창이 자동 차단 안내인지 접근성으로 보고, 맞으면 바로 그 화면으로 보낸다. */
    fun watchDialog() {
        if (!AutoBlocker.exists(ctx)) return
        scope.launch {
            repeat(WATCH_TIMES) {
                delay(WATCH_MS)
                val svc = EveAccessibilityService.instance ?: return@launch
                val blocked = withContext(Dispatchers.Default) {
                    runCatching {
                        svc.foregroundSnapshot()?.let { (snap, pkg) ->
                            InstallDialog.blocked(pkg, snap.root.flatten().flatMap { listOfNotNull(it.text, it.contentDesc) })
                        }
                    }.getOrNull() == true
                }
                if (blocked) {
                    onBlocked()
                    return@launch
                }
            }
        }
    }

    private fun openBlocker() {
        val opened = AutoBlocker.open(ctx)
        val text = if (opened) "자동 차단을 끄고 빌레로 돌아오면 설치를 이어갈게요"
        else "설정 → 보안 및 개인정보 보호에서 자동 차단을 끄고 돌아와 주세요"
        Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()
    }

    /** manual=false면 하루 1번만, 오류는 조용히 넘김. 최신일 때만 확인 시각을 기록(새 버전 알림이 사라지지 않게). */
    private suspend fun check(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && now - settings.lastUpdateCheck < DAY_MS) return
        val cur = _state.value
        if (cur is UpdateUi.Checking || cur is UpdateUi.Downloading) return
        if (!manual && cur is UpdateUi.Available) return
        _state.value = UpdateUi.Checking
        _state.value = when (val r = GitHubUpdater(settings.githubToken).check(BuildConfig.VERSION_CODE)) {
            is UpdateCheck.Available -> UpdateUi.Available(r.c)
            UpdateCheck.UpToDate -> UpdateUi.UpToDate.also { settings.lastUpdateCheck = now }
            is UpdateCheck.Error -> if (manual) UpdateUi.Error(r.message) else UpdateUi.Idle
        }
    }

    private suspend fun install() {
        val c = (_state.value as? UpdateUi.Available)?.c ?: return
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            // 자동 차단이 켜져 있으면 이 설정은 누를 수 없으니 차단부터 끄게 한다.
            if (onBlocked()) return
            Toast.makeText(ctx, "'출처를 알 수 없는 앱 설치'를 허용한 뒤 다시 눌러 주세요", Toast.LENGTH_LONG).show()
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        _state.value = UpdateUi.Downloading
        val file = File(ctx.cacheDir, "update.apk")
        GitHubUpdater(settings.githubToken).downloadApk(c, file)?.let {
            _state.value = UpdateUi.Error(it)
            return
        }
        try {
            withContext(Dispatchers.IO) { commit(file) }
            _state.value = UpdateUi.Available(c)
        } catch (e: Exception) {
            _state.value = UpdateUi.Error("설치를 시작하지 못했어요. PC로 업데이트해 주세요")
        } finally {
            file.delete() // 세션이 이미 복사본을 갖고 있음
        }
    }

    private fun commit(file: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        try {
            writeAndCommit(installer, id, file)
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun writeAndCommit(installer: PackageInstaller, id: Int, file: File) {
        installer.openSession(id).use { session ->
            session.openWrite("eve.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java), flags)
            session.commit(pi.intentSender)
        }
    }
}
