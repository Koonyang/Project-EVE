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
import eve.core.life.PayNotice
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 알림 읽기와 결제 문자 기록. 둘은 따로 켜고 끈다. 보안 원칙:
 * - 결제 문자는 AI에 보내지 않는다. 폰 안에서 읽어 날짜·가게·금액만 남긴다([PayLog]).
 * - 알림 본문은 메모리에서만 다룬다. 파일·로그에 남기지 않는다.
 * - AI에는 민감정보를 가리고 보낸 사람 이름도 뺀 글만 보낸다.
 * - 제안은 알림으로만, 실행은 사용자가 눌러야만.
 */
class EveNotificationListener : NotificationListenerService() {
    companion object {
        /** 결제는 온 차례대로 하나씩. 서비스가 끊겨도 저장은 끝낸다. */
        private val PAY = Dispatchers.IO.limitedParallelism(1)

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
        // 끊겨 있던 사이에 온 결제 문자. 이미 적은 것은 표식으로 걸러진다.
        runCatching { activeNotifications }.getOrNull()?.forEach { payment(it) }
    }

    override fun onListenerDisconnected() = scope.cancel()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** 결제 문자면 true. 기록은 켜져 있을 때만 하고, 꺼져 있어도 결제 문자를 AI 쪽으로 넘기지 않는다. */
    private fun payment(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName !in BlockSequence.SUPPORTED || sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        val extras = sbn.notification.extras
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        // 잇달아 온 문자는 한 알림에 쌓이므로 모두 본다.
        val texts = messages(sbn).mapNotNull { m -> m.getCharSequence("text")?.let { it.toString() to m.getLong("time", sbn.postTime) } }
            .ifEmpty { listOfNotNull(plain(sbn)?.let { it to sbn.postTime }) }
        val pays = texts.filter { (t, at) -> PayNotice.read(t, Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDateTime()) != null }
        if (pays.isEmpty()) return false
        val app = applicationContext as EveApp
        if (sender.isNotEmpty() && app.payLog.enabled) app.scope.launch(PAY) { pays.forEach { (t, at) -> app.payLog.receive(sender, t, at) } }
        return texts.last() in pays
    }

    private fun messages(sbn: StatusBarNotification) =
        sbn.notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.mapNotNull { it as? android.os.Bundle }.orEmpty()

    private fun plain(sbn: StatusBarNotification) = sbn.notification.extras.let {
        it.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: it.getCharSequence(Notification.EXTRA_TEXT)
    }?.toString()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (payment(sbn)) return
        val app = applicationContext as EveApp
        val s = app.settings
        if (!s.noticeAwareEnabled || app.nap.asleep.value) return
        val pkg = sbn.packageName
        if (pkg !in ScreenGuard.MESSAGING) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        // 대화형 알림은 쌓인 글 대신 마지막 메시지만 본다.
        val messages = messages(sbn)
        val body = (messages.lastOrNull()?.getCharSequence("text")?.toString() ?: plain(sbn))?.trim().orEmpty()
        if (title.isEmpty() || body.isEmpty()) return
        if (dedup.seenMessage(pkg, title, body)) return
        if (AwarePatterns.isOtp(body)) return
        // 저장된 연락처는 문자 앱이 이름으로 보여 준다. 카톡은 늘 아는 사람으로 본다.
        val known = pkg == "com.kakao.talk" || !AwarePatterns.looksLikeNumber(title)
        if (known && !AwarePatterns.hasSchedule(body)) return
        val allowSpam = !known && pkg in BlockSequence.SUPPORTED
        val open = n.contentIntent
        if (allowSpam && AwarePatterns.isMarkedAd(body)) {
            open?.takeIf { !dedup.seenSpamSender(pkg, title) }?.let { suggest(app, NoticeSuggestion.Block(pkg, it)) }
            return
        }
        if (!s.isConfigured) return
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
                val reply = s.lightClient()
                    .complete(AwareAi.noticeMessages(redacted, at), emptyList()).content
                val suggestion = when (val v = AwareAi.parseNotice(reply, at, allowSpam)) {
                    NoticeVerdict.Spam -> open?.takeIf { !dedup.seenSpamSender(pkg, title) }?.let { NoticeSuggestion.Block(pkg, it) }
                    is NoticeVerdict.Event -> NoticeSuggestion.Calendar(v.event)
                    NoticeVerdict.None -> null
                } ?: return@launch
                if (!s.noticeAwareEnabled) return@launch
                suggest(app, suggestion)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("NoticeAware", "skip: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun suggest(app: EveApp, s: NoticeSuggestion) = NoticeNotifier.show(app, app.noticeSuggestions.add(s), s)

    private fun CoroutineScope.isActiveScope() = coroutineContext[kotlinx.coroutines.Job]?.isActive == true
}
