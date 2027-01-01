package dev.eve.assistant.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleCards

/** 설치 세션 결과. 사용자 확인이 필요하면 시스템 설치 화면을 띄운다. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        android.util.Log.i("EveUpdate", "설치 결과 $status: $detail")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let {
                    context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    (context.applicationContext as EveApp).updater.watchDialog()
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> (context.applicationContext as EveApp).updater.onAborted()
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                if (!(context.applicationContext as EveApp).updater.onBlocked()) toastFailure(context, status, detail)
            else -> toastFailure(context, status, detail)
        }
    }

    private fun toastFailure(context: Context, status: Int, detail: String?) =
        VilleCards.result(context, failureText(status, detail))

    /** 실패 원인별 안내. 자동 차단 얘기는 시스템이 '막음'이라고 할 때만 한다. */
    private fun failureText(status: Int, detail: String?): String {
        val why = when (status) {
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "설치가 차단됐어요. 삼성 자동 차단이나 기기 정책을 확인해 주세요"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "설치된 앱과 충돌해요(서명이 다르거나 더 낮은 버전). PC로 지우고 다시 설치해 주세요"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "저장 공간이 부족해요"
            PackageInstaller.STATUS_FAILURE_INVALID -> "받은 설치 파일이 깨졌어요. 다시 받아 주세요"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "이 기기와 호환되지 않는 설치 파일이에요"
            else -> "설치에 실패했어요"
        }
        return if (detail.isNullOrBlank()) "$why ($status)" else "$why ($status: ${detail.take(80)})"
    }
}
