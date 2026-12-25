package dev.eve.assistant.exec

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import eve.core.AppEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 다른 앱 화면을 띄우는 공통 도우미. onLaunched는 화면을 띄운 뒤 불린다(대화창 닫기). */
class Launcher(private val context: Context, private val onLaunched: () -> Unit) {
    /** null이면 성공, 아니면 오류 문자열. */
    suspend fun start(intent: Intent, launches: Boolean): String? = withContext(Dispatchers.Main) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (launches) onLaunched()
            null
        } catch (e: ActivityNotFoundException) {
            "처리할 수 있는 앱 없음"
        } catch (e: SecurityException) {
            "권한 없음: ${e.message}"
        }
    }

    suspend fun view(url: String): String? =
        start(Intent(Intent.ACTION_VIEW, Uri.parse(url)), launches = true)?.let {
            if (it == "처리할 수 있는 앱 없음") "열 수 있는 앱 없음" else it
        }

    fun apps(): List<AppEntry> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }
    }
}

/** 권한이 있으면 null, 없으면 AI에 돌려줄 안내. */
internal fun Context.missing(permission: String): String? =
    if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) null
    else "권한 없음: ${permission.substringAfterLast('.')}. EVE 앱의 '시작하기' 화면에서 권한을 허용해 달라고 안내할 것"
