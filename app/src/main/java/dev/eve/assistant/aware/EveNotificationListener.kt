package dev.eve.assistant.aware

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.eve.assistant.EveApp
import eve.core.aware.AwareAi
import eve.core.aware.AwarePatterns
import eve.core.aware.BlockSequence
import eve.core.aware.NoticeVerdict
import eve.core.aware.ScreenGuard
import eve.core.aware.NoticeDedup
import eve.core.aware.NoticeText
import eve.core.call.CallFollowUps
import eve.core.call.Redactor
import eve.core.chatClientFor
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 알림 읽기. 보안 원칙:
 * - 알림 본문은 메모리에서만 다룬다. 파일·로그에 남기지 않는다.
 * - AI에는 민감정보를 가리고 보낸 사람 이름도 뺀 글만 보낸다.
 * - 제안은 알림으로만, 실행은 사용자가 눌러야만.
 */
class EveNotificationListener : NotificationListenerService() {
    companion object {
        fun isEnabled(ctx: Context): Boolean {
            val list = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(ctx, EveNotificationListener::class.java)
            return list.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dedup = NoticeDedup()

    override fun onListenerConnected() {
        if (!scope.isActiveScope()) scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onListenerDisconnected() = scope.cancel()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = applicationContext as EveApp
        val s = app.settings
        if (!s.noticeAwareEnabled || !s.isConfigured) return
        val pkg = sbn.packageName
        if (pkg !in ScreenGuard.MESSAGING) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        // 대화형 알림은 쌓인 글 대신 마지막 메시지만 본다.
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.mapNotNull { it as? android.os.Bundle }.orEmpty()
        val body = (messages.lastOrNull()?.getCharSequence("text")
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim().orEmpty()
        if (title.isEmpty() || body.isEmpty()) return
        if (dedup.seenMessage(pkg, title, body)) return
        if (AwarePatterns.isOtp(body)) return
        // 저장된 연락처는 문자 앱이 이름으로 보여 준다. 카톡은 늘 아는 사람으로 본다.
        val known = pkg == "com.kakao.talk" || !AwarePatterns.looksLikeNumber(title)
        if (known && !AwarePatterns.hasSchedule(body)) return
        val allowSpam = !known && pkg in BlockSequence.SUPPORTED
        val open = n.contentIntent
        // 보낸 사람, 방 이름, 단톡방 참여자 이름은 모두 뺀다.
        val names = buildList {
            add(title)
            extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.let { add(it.toString()) }
            messages.forEach { m -> m.getCharSequence("sender")?.let { add(it.toString()) } }
        }
        val redacted = NoticeText.scrub(Redactor.redact(body), names)
        val at = LocalDateTime.now()

        scope.launch {
            try {
                val reply = chatClientFor(s.baseUrl, s.apiKey, s.model, s.fallbackModel)
                    .complete(AwareAi.noticeMessages(redacted, at), emptyList()).content
                val suggestion = when (val v = AwareAi.parseNotice(reply, at, allowSpam)) {
                    NoticeVerdict.Spam -> open?.takeIf { !dedup.seenSpamSender(pkg, title) }?.let { NoticeSuggestion.Block(pkg, it) }
                    is NoticeVerdict.Event -> NoticeSuggestion.Calendar(v.event)
                    NoticeVerdict.None -> null
                } ?: return@launch
                if (!s.noticeAwareEnabled) return@launch
                NoticeNotifier.show(app, app.noticeSuggestions.add(suggestion), suggestion)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("NoticeAware", "skip: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun CoroutineScope.isActiveScope() = coroutineContext[kotlinx.coroutines.Job]?.isActive == true
}
