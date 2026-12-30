package dev.eve.assistant.update

import android.content.Context
import android.content.Intent
import android.provider.Settings

/** 삼성 '보안 위험 자동 차단'. 끄는 건 본인 인증이 필요해 사람이 하고, 여기서는 상태를 읽고 화면만 연다. */
object AutoBlocker {
    private const val PACKAGE = "com.samsung.android.rampart"
    private const val KEY = "rampart_main_switch_enabled"

    /** 켜짐 여부. 공개된 설정이 아니라서 없거나 못 읽으면 null. */
    fun isOn(ctx: Context): Boolean? =
        when (runCatching { Settings.Secure.getString(ctx.contentResolver, KEY) }.getOrNull()) {
            "1" -> true
            "0" -> false
            else -> null
        }

    fun exists(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess

    /** 자동 차단 화면을 연다. 안 열리는 버전이면 보안 설정으로. */
    fun open(ctx: Context): Boolean = listOf(
        Intent("$PACKAGE.action.MAIN_SETTING_ACTIVITY").setPackage(PACKAGE),
        Intent().setClassName(PACKAGE, "$PACKAGE.ui.MainSettingActivity"),
        Intent(Settings.ACTION_SECURITY_SETTINGS),
    ).any { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
}
