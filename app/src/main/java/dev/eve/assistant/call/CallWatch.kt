package dev.eve.assistant.call

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.eve.assistant.EveApp
import dev.eve.assistant.voice.OfflineAsr
import eve.core.ChatApiException
import eve.core.call.CallFollowUps
import eve.core.call.CallRecording
import eve.core.call.Counterpart
import eve.core.call.PcmChunks
import eve.core.call.Redactor
import eve.core.chatClientFor
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

private const val TRIGGER = "call_watch_trigger"
private const val PROCESS = "call_watch_process"
private const val MAX_SEC = 15 * 60
private const val MAX_AGE_SEC = 6 * 3600L

fun audioPermission(): String =
    if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

/** 새 오디오 파일이 생기면 깨어나는 감시 작업을 건다(앱이 꺼져 있어도 시스템이 깨움). */
fun scheduleCallWatch(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
    val req = OneTimeWorkRequestBuilder<CallTriggerWorker>()
        .setConstraints(Constraints.Builder()
            .addContentUriTrigger(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(15, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(2, TimeUnit.MINUTES)
            .build())
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(TRIGGER, policy, req)
}

/** 끄면 작업·제안·알림을 모두 지운다. */
fun stopCallWatch(context: Context) {
    val wm = WorkManager.getInstance(context)
    wm.cancelUniqueWork(TRIGGER); wm.cancelUniqueWork(PROCESS)
    val store = (context.applicationContext as EveApp).callFollowUps
    CallNotifier.cancelAll(context, store.items.value.map { it.id })
    store.clear()
}

class CallTriggerWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as EveApp
        if (!app.settings.callFollowUpEnabled) return Result.success()
        WorkManager.getInstance(app).enqueueUniqueWork(PROCESS, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<CallProcessWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build())
        scheduleCallWatch(app, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}

/**
 * 새 통화녹음 처리. 보안 원칙:
 * - 음성·받아쓰기는 메모리에서만 다루고 디스크·로그에 남기지 않는다(쓴 뒤 0으로 덮음).
 * - 받아쓰기는 기기 안(SenseVoice)에서만. AI에는 민감정보를 가리고 상대 이름도 뺀 글만 보낸다.
 * - AI 답은 허용 목록 형태만 받아들이고, 실행은 사용자가 알림에서 눌러야만 한다.
 * - 저장된 연락처와의 통화만 처리. 모르는 번호는 건너뛴다.
 */
class CallProcessWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as EveApp
        val s = app.settings
        if (!s.callFollowUpEnabled) return Result.success()
        if (app.checkSelfPermission(audioPermission()) != PackageManager.PERMISSION_GRANTED) return Result.success()
        for (row in newRecordings(s.callWatermark)) {
            val outcome = runCatching { handle(app, row) }
            val err = outcome.exceptionOrNull()
            // 네트워크가 잠깐 끊긴 거면 이 녹음부터 다시(최대 3번).
            if (err is ChatApiException && err.code == null && runAttemptCount < 3) return Result.retry()
            if (err != null) android.util.Log.w("CallWatch", "skip: ${err.javaClass.simpleName}")
            s.callWatermark = maxOf(s.callWatermark, row.added)
        }
        OfflineAsr.release()
        return Result.success()
    }

    private data class Row(val uri: Uri, val name: String, val path: String?, val added: Long)

    private fun newRecordings(since: Long): List<Row> {
        val col = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val proj = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.DATE_ADDED)
        val out = mutableListOf<Row>()
        applicationContext.contentResolver.query(col, proj, "${MediaStore.Audio.Media.DATE_ADDED} > ?",
            arrayOf(since.toString()), "${MediaStore.Audio.Media.DATE_ADDED} ASC")?.use { c ->
            while (c.moveToNext()) {
                out += Row(ContentUris.withAppendedId(col, c.getLong(0)), c.getString(1) ?: continue, c.getString(2), c.getLong(3))
            }
        }
        return out
    }

    private suspend fun handle(app: EveApp, row: Row) {
        if (!CallRecording.isCallRecording(row.path, row.name)) return
        if (System.currentTimeMillis() / 1000 - row.added > MAX_AGE_SEC) return
        val party = when (val c = CallRecording.counterpart(row.name)) {
            is Counterpart.Name -> c.name
            is Counterpart.Number -> contactName(c.digits) ?: return
            Counterpart.Unknown -> return
        }
        val s = app.settings
        if (!s.isConfigured || !OfflineAsr.isInstalled(app)) return

        val pcm = AudioDecoder.decode(app, row.uri, MAX_SEC) ?: return
        val text = StringBuilder()
        try {
            for (r in PcmChunks.split(pcm, AudioDecoder.RATE)) {
                val chunk = pcm.copyOfRange(r.first, r.last + 1)
                try {
                    OfflineAsr.recognize(app, chunk)?.let { text.append(it).append(' ') }
                } finally {
                    chunk.fill(0)
                }
            }
        } finally {
            pcm.fill(0)
        }
        if (text.isBlank()) return
        val redacted = Redactor.redact(text.toString()).replace(party, CallFollowUps.PARTY)
        text.setLength(0)
        val callTime = LocalDateTime.ofInstant(Instant.ofEpochSecond(row.added), ZoneId.systemDefault())
        val reply = chatClientFor(s.baseUrl, s.apiKey, s.model, s.fallbackModel)
            .complete(CallFollowUps.messages(redacted, callTime), emptyList()).content
        for (item in CallFollowUps.parse(reply, callTime.toLocalDate(), party)) {
            CallNotifier.show(app, app.callFollowUps.add(item))
        }
    }

    private fun contactName(digits: String): String? {
        if (applicationContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(digits))
        return runCatching {
            applicationContext.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}
