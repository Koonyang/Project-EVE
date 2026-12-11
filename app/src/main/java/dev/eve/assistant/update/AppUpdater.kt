package dev.eve.assistant.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import dev.eve.assistant.BuildConfig
import dev.eve.assistant.data.SecureSettings
import eve.core.update.GitHubUpdater
import eve.core.update.UpdateCandidate
import eve.core.update.UpdateCheck
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(val c: UpdateCandidate) : UpdateUi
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
    }

    /** 화면이 사라져도 확인·설치가 중간에 끊겨 상태가 멈추지 않도록 앱 수준 스코프에서 실행. */
    private val scope = MainScope()

    fun requestCheck(manual: Boolean) { scope.launch { check(manual) } }

    fun requestInstall() { scope.launch { install() } }

    /** manual=false면 하루 1번만, 오류는 조용히 넘김. 최신일 때만 확인 시각을 기록(새 버전 알림이 사라지지 않게). */
    private suspend fun check(manual: Boolean) {
        val token = settings.githubToken
        if (token.isBlank()) {
            if (manual) _state.value = UpdateUi.Error("GitHub 토큰을 먼저 입력해 주세요")
            return
        }
        val now = System.currentTimeMillis()
        if (!manual && now - settings.lastUpdateCheck < DAY_MS) return
        val cur = _state.value
        if (cur is UpdateUi.Checking || cur is UpdateUi.Downloading) return
        if (!manual && cur is UpdateUi.Available) return
        _state.value = UpdateUi.Checking
        _state.value = when (val r = GitHubUpdater(token).check(BuildConfig.VERSION_CODE)) {
            is UpdateCheck.Available -> UpdateUi.Available(r.c)
            UpdateCheck.UpToDate -> UpdateUi.UpToDate.also { settings.lastUpdateCheck = now }
            is UpdateCheck.Error -> if (manual) UpdateUi.Error(r.message) else UpdateUi.Idle
        }
    }

    private suspend fun install() {
        val c = (_state.value as? UpdateUi.Available)?.c ?: return
        if (!ctx.packageManager.canRequestPackageInstalls()) {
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
