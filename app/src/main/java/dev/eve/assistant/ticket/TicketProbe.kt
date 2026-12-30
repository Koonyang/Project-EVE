package dev.eve.assistant.ticket

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.edit
import dev.eve.assistant.EveApp
import dev.eve.assistant.MainActivity
import dev.eve.assistant.R
import eve.core.ticket.PageProbe
import eve.core.ticket.PageShot
import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 표 감시를 만들기 전 폰 시험(버릴 코드). 예매 페이지가 화면 밖 WebView에서도 열리는지
 * 5분 간격으로 세 번만 확인하고 기록한다. 본 감시를 만들면 이 파일과 TicketProbeScreen을 지운다.
 */
class TicketProbe(private val app: EveApp) {
    private val prefs = app.getSharedPreferences("ticket_probe", Context.MODE_PRIVATE)
    private val file = File(app.filesDir, "ticket-probe.txt")
    private val _lines = MutableStateFlow(prefs.getString(LINES, null)?.lines().orEmpty())
    private val _left = MutableStateFlow(prefs.getInt(LEFT, 0))

    /** 시험 결과 한 줄씩. */
    val lines: StateFlow<List<String>> = _lines
    /** 남은 숨은 시험 횟수. */
    val left: StateFlow<Int> = _left

    private fun now() = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))

    suspend fun record(label: String, shot: PageShot?, status: Int?, error: String?) {
        val at = now()
        withContext(Dispatchers.IO) { file.appendText(PageProbe.entry(label, at, shot, status, error)) }
        val next = (_lines.value + PageProbe.summary(label, at, shot, PageProbe.judge(shot, status, error))).takeLast(20)
        prefs.edit { putString(LINES, next.joinToString("\n")) }
        _lines.value = next
    }

    fun start(url: String) {
        prefs.edit { putString(URL, url) }
        setLeft(RUNS)
        schedule()
    }

    fun stop() { setLeft(0); alarms()?.cancel(tick()) }

    fun clear() {
        stop()
        file.delete()
        prefs.edit { clear() }
        _lines.value = emptyList()
    }

    /** 화면 없이 한 번 열어 본다. 폰을 쓰는 중이어도 보이지 않는다. */
    suspend fun runHidden() {
        val url = prefs.getString(URL, null)
        if (_left.value <= 0 || url == null) return
        val late = (System.currentTimeMillis() - prefs.getLong(DUE, 0)) / 1000
        // 도중에 앱이 죽어도 끝없이 되풀이하지 않게 횟수부터 줄이고 다음 알람을 건다.
        setLeft(_left.value - 1)
        if (_left.value > 0) schedule()
        val label = "숨은 시험 ${RUNS - _left.value}/$RUNS"
        withHiddenPage(app) { web, client ->
            web.loadUrl(url)
            delay(LOAD_MS)
            record("$label (${late}초 늦음)", web.shot(), client.status, client.error)
        }
        if (_left.value == 0) notifyDone()
    }

    /** 기록을 다운로드 폴더에 저장하고 파일 이름을 돌려준다. */
    suspend fun export(): String? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        val name = "ville-ticket-${System.currentTimeMillis() / 1000}.txt"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        }
        val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
        try {
            app.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return@withContext null
            name
        } catch (_: IOException) {
            app.contentResolver.delete(uri, null, null)
            null
        }
    }

    private fun setLeft(n: Int) { prefs.edit { putInt(LEFT, n) }; _left.value = n }

    private fun alarms() = app.getSystemService(AlarmManager::class.java)

    private fun tick() = PendingIntent.getBroadcast(app, 0, Intent(app, TicketProbeReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun schedule() {
        val am = alarms() ?: return
        val at = System.currentTimeMillis() + GAP_MS
        prefs.edit { putLong(DUE, at) }
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick())
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick())
    }

    private fun notifyDone() {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "표 조회 시험", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            nm.notify(NOTICE, Notification.Builder(app, CH).setSmallIcon(R.drawable.ic_stat_working)
                .setContentTitle("표 조회 시험이 끝났어요").setContentText("설정 > 표 조회 시험에서 파일로 저장해 주세요")
                .setContentIntent(open).setAutoCancel(true).build())
        }
    }

    companion object {
        const val RUNS = 3
        private const val GAP_MS = 5 * 60_000L
        /** 알람 수신기가 쓸 수 있는 시간(60초) 안에서 끝낸다. */
        private const val LOAD_MS = 25_000L
        private const val URL = "url"
        private const val LEFT = "left"
        private const val DUE = "due"
        private const val LINES = "lines"
        private const val CH = "ticket_probe"
        private const val NOTICE = 0x71
    }
}

class TicketProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as EveApp
        val pending = goAsync()
        app.scope.launch { try { app.ticketProbe.runHidden() } finally { pending.finish() } }
    }
}
