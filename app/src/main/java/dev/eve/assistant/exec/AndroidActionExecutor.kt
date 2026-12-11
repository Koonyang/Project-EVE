package dev.eve.assistant.exec

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.telephony.SmsManager
import eve.core.Action
import eve.core.ActionExecutor
import eve.core.AppEntry
import eve.core.ConfirmGate
import eve.core.ActionGuard
import eve.core.SecurityContext
import eve.core.Unlocker
import eve.core.matchApp
import eve.core.searchUrl
import eve.core.NEED_UNLOCK
import eve.core.routine.Routine
import dev.eve.assistant.access.PlayResult
import dev.eve.assistant.access.RoutinePlayer
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Notification
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidActionExecutor(
    private val context: Context,
    private val gate: ConfirmGate,
    private val securityProvider: () -> SecurityContext = { SecurityContext() },
    private val unlockerProvider: () -> Unlocker? = { null },
    private val onLaunched: () -> Unit = {},
    private val routines: () -> List<Routine> = { emptyList() },
    /** 재생 후 결과. 대화창이 닫힌 뒤라 따로 음성으로 알릴 때 사용. */
    private val onRoutineResult: (String) -> Unit = {},
) : ActionExecutor {

    private val guard = ActionGuard(
        security = securityProvider,
        confirm = { title, detail -> gate.ask(title, detail) },
        unlocker = unlockerProvider,
    )

    override suspend fun execute(action: Action): String {
        val target = (action as? Action.SendSms)?.to ?: (action as? Action.Call)?.to
        val favorite = target != null && isFavorite(target)
        guard.check(action, favorite) { describeForConfirm(action) }?.let { return it }
        return executeAction(action)
    }

    private suspend fun describeForConfirm(action: Action): Pair<String, String> = when (action) {
        is Action.SendSms -> "문자 보내기" to "받는 사람: ${describe(action.to)}\n\n${action.body}"
        is Action.Call -> "전화 걸기" to describe(action.to)
        is Action.OpenApp -> "앱 실행" to action.name
        is Action.SearchInApp -> "검색" to "${action.app}: ${action.query}"
        is Action.OpenUrl -> "열기" to action.url
        is Action.RunRoutine -> "루틴 실행" to action.name
        else -> "실행" to action.toString()
    }

    private suspend fun executeAction(action: Action): String {
        return when (action) {
        is Action.SetAlarm -> {
            val i = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, action.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            action.label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            action.days?.let { i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(it)) }
            start(i, launches = false) ?: "알람을 %02d:%02d에 맞춤".format(action.hour, action.minute)
        }

        is Action.SetTimer -> {
            val i = Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, action.seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            action.label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            start(i, launches = false) ?: "타이머 ${action.seconds}초 시작"
        }

        is Action.FindContact -> missing(Manifest.permission.READ_CONTACTS) ?: findContacts(action.name)

        is Action.SendSms -> missing(Manifest.permission.SEND_SMS) ?: run {
            val who = describe(action.to)
            withContext(Dispatchers.IO) {
                val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
                else @Suppress("DEPRECATION") SmsManager.getDefault()
                sms.sendMultipartTextMessage(action.to, null, sms.divideMessage(action.body), null, null)
            }
            "문자 전송함: $who"
        }

        is Action.Call -> missing(Manifest.permission.CALL_PHONE) ?: run {
            val who = describe(action.to)
            start(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", action.to, null)), launches = true)
                ?: "전화 거는 중: $who"
        }

        is Action.OpenApp -> {
            val app = matchApp(action.name, launcherApps())
            if (app == null) "설치된 앱 중 '${action.name}'을 찾지 못함"
            else {
                val i = context.packageManager.getLaunchIntentForPackage(app.packageName)
                if (i == null) "앱을 실행할 수 없음: ${app.label}"
                else start(i, launches = true) ?: "${app.label} 실행함"
            }
        }

        is Action.SearchInApp -> {
            val url = searchUrl(action.app, action.query)
            if (url == null) "지원하지 않는 앱: ${action.app}"
            else view(url) ?: "${action.app}에서 '${action.query}' 검색 결과를 엶"
        }

        is Action.OpenUrl -> view(action.url) ?: "열었음: ${action.url}"

        is Action.RunRoutine -> runRoutine(action.name)
        }
    }

    private suspend fun runRoutine(name: String): String {
        val key = name.filterNot { it.isWhitespace() }.lowercase()
        val r = routines().firstOrNull { it.name.filterNot { c -> c.isWhitespace() }.lowercase() == key }
            ?: return "등록된 루틴 없음: $name"
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
        if (locked && unlockerProvider()?.unlock() != true) return NEED_UNLOCK
        withContext(Dispatchers.Main) { onLaunched() }
        val out = when (val res = RoutinePlayer(context).play(r)) {
            PlayResult.Ok -> "${r.name} 화면 열었어요"
            is PlayResult.Failed -> "${res.step}단계 '${res.label}'을 못 찾았어요. 다시 녹화해 주세요".also { notifyFailure(it) }
            PlayResult.ServiceOff -> "접근성 권한이 꺼져 있어요. 빌레 앱 루틴 탭에서 켜 주세요"
            PlayResult.AppMissing -> "앱이 설치되어 있지 않아요"
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(context, out, Toast.LENGTH_LONG).show()
            onRoutineResult(out)
        }
        return out
    }

    private fun notifyFailure(text: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("routine", "루틴", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(
            7301,
            Notification.Builder(context, "routine")
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("루틴 실패")
                .setContentText(text)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** null이면 성공, 아니면 오류 문자열. */
    private suspend fun start(intent: Intent, launches: Boolean): String? = withContext(Dispatchers.Main) {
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

    private suspend fun view(url: String): String? =
        start(Intent(Intent.ACTION_VIEW, Uri.parse(url)), launches = true)?.let {
            if (it == "처리할 수 있는 앱 없음") "열 수 있는 앱 없음" else it
        }

    private fun missing(permission: String): String? =
        if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) null
        else "권한 없음: ${permission.substringAfterLast('.')}. EVE 앱의 '시작하기' 화면에서 권한을 허용해 달라고 안내할 것"

    private fun launcherApps(): List<AppEntry> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }
    }

    private suspend fun findContacts(name: String): String = withContext(Dispatchers.IO) {
        val cols = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        val found = linkedSetOf<String>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, cols,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        )?.use { c ->
            while (c.moveToNext() && found.size < 5) {
                found += "${c.getString(0)}: ${c.getString(1).filter { it.isDigit() || it == '+' }}"
            }
        }
        if (found.isEmpty()) "'$name'과 일치하는 연락처 없음" else found.joinToString("\n")
    }

    /** 번호에 해당하는 연락처 이름이 있으면 "이름 (번호)" 형태로. */
    private suspend fun describe(number: String): String = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext number
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val name = try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) {
            null
        }
        if (name == null) number else "$name ($number)"
    }

    /** 번호가 즐겨찾기(별표) 연락처인지. */
    private suspend fun isFavorite(number: String): Boolean = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext false
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.STARRED), null, null, null)
                ?.use { c -> generateSequence { if (c.moveToNext()) c.getInt(0) else null }.any { it == 1 } } ?: false
        } catch (e: Exception) {
            false
        }
    }


}
