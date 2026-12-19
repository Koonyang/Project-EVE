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
/** AI가 잠깐 못 받을 때(네트워크·429 한도·5xx) 다시 시도하는 횟수. 2분부터 두 배씩, 합쳐 약 1시간. */
private const val MAX_TRIES = 6

/** 기다리면 풀릴 수 있는 오류인가. */
private fun retryable(e: Throwable?) = e is ChatApiException && (e.code == null || e.code == 429 || (e.code ?: 0) >= 500)

private fun aiRequest(b: androidx.work.OneTimeWorkRequest.Builder) = b
    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
    .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)

/** 단계 로그. 내용(받아쓰기·이름)은 남기지 않는다. adb logcat -s CallWatch */
private fun log(msg: String) = android.util.Log.i("CallWatch", msg)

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
        log("트리거: 새 오디오 감지")
        WorkManager.getInstance(app).enqueueUniqueWork(PROCESS, ExistingWorkPolicy.APPEND_OR_REPLACE,
            aiRequest(OneTimeWorkRequestBuilder<CallProcessWorker>()).build())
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
        if (app.checkSelfPermission(audioPermission()) != PackageManager.PERMISSION_GRANTED) { log("중단: 오디오 권한 없음"); return Result.success() }
        val rows = newRecordings(s.callWatermark)
        log("처리 시작: 새 오디오 ${rows.size}개 (기준 ${s.callWatermark})")
        for (row in rows) {
            val outcome = runCatching { handle(app, row) }
            val err = outcome.exceptionOrNull()
            // 네트워크·AI 한도(429)·서버 오류면 이 녹음부터 나중에 다시. 처리 완료로 넘기지 않는다.
            if (retryable(err) && runAttemptCount < MAX_TRIES - 1) {
                log("나중에 다시: ${(err as ChatApiException).code ?: "네트워크"} (${runAttemptCount + 1}/$MAX_TRIES)")
                OfflineAsr.release()
                return Result.retry()
            }
            if (err != null) {
                log("오류로 건너뜀: ${err.javaClass.simpleName} ${(err as? ChatApiException)?.code ?: ""}")
                CallNotifier.failed(app, (err as? ChatApiException)?.code)
            }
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
        val ext = row.name.substringAfterLast('.', "")
        if (!CallRecording.isCallRecording(row.path, row.name)) { log("건너뜀: 통화녹음 아님 (경로=${row.path}, 확장자=$ext)"); return }
        if (System.currentTimeMillis() / 1000 - row.added > MAX_AGE_SEC) { log("건너뜀: 6시간 지난 녹음"); return }
        val party = when (val c = CallRecording.counterpart(row.name)) {
            is Counterpart.Name -> c.name
            is Counterpart.Number -> contactName(c.digits) ?: run { log("건너뜀: 연락처에 없는 번호"); return }
            Counterpart.Unknown -> { log("건너뜀: 파일명에서 상대 못 찾음"); return }
        }
        val s = app.settings
        if (!s.isConfigured) { log("건너뜀: AI 키 미설정"); return }
        if (!OfflineAsr.isInstalled(app)) { log("건너뜀: 오프라인 음성 인식 모델 없음"); return }

        val pcm = AudioDecoder.decode(app, row.uri, MAX_SEC) ?: run { log("건너뜀: 오디오 디코딩 실패"); return }
        log("디코딩 ${pcm.size / AudioDecoder.RATE}초")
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
        log("받아쓰기 ${text.length}자")
        if (text.isBlank()) { log("건너뜀: 받아쓰기 비어 있음"); return }
        val redacted = Redactor.redact(text.toString()).replace(party, CallFollowUps.PARTY)
        text.setLength(0)
        val callTime = LocalDateTime.ofInstant(Instant.ofEpochSecond(row.added), ZoneId.systemDefault())
        val reply = chatClientFor(s.baseUrl, s.apiKey, s.model, s.fallbackModel)
            .complete(CallFollowUps.messages(redacted, callTime), emptyList()).content
        val items = CallFollowUps.parse(reply, callTime.toLocalDate(), party)
        log("AI 답 ${reply?.length ?: 0}자, 원래 항목 종류=${Regex("\"type\"\\s*:\\s*\"(\\w+)\"").findAll(reply.orEmpty()).map { it.groupValues[1] }.toList()}, 통과 ${items.size}개")
        for (item in items) {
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

/** 물어본 제안에 답이 오면 AI로 완성해 새 제안 알림을 띄운다. */
fun answerFollowUp(context: Context, id: Int, answer: String) {
    WorkManager.getInstance(context).enqueue(aiRequest(OneTimeWorkRequestBuilder<CallAnswerWorker>())
        .setInputData(androidx.work.workDataOf("id" to id, "answer" to answer.take(CallFollowUps.MAX_ANSWER)))
        .build())
}

class CallAnswerWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as EveApp
        val s = app.settings
        val id = inputData.getInt("id", -1)
        val answer = inputData.getString("answer")?.takeIf { it.isNotBlank() } ?: return Result.success()
        val ask = app.callFollowUps.get(id)?.item as? eve.core.call.FollowUp.Ask ?: run { log("답: 질문 없음(만료)"); return Result.success() }
        if (!s.isConfigured) return Result.success()
        val now = LocalDateTime.now()
        val reply = try {
            chatClientFor(s.baseUrl, s.apiKey, s.model, s.fallbackModel)
                .complete(CallFollowUps.answerMessages(ask, answer, now), emptyList()).content
        } catch (e: ChatApiException) {
            log("답 처리 오류: ${e.code ?: "네트워크"}")
            if (retryable(e) && runAttemptCount < MAX_TRIES - 1) return Result.retry()
            CallNotifier.failed(app, e.code)
            return Result.success()
        }
        app.callFollowUps.remove(id)
        val items = CallFollowUps.parse(reply, now.toLocalDate(), ask.party.ifBlank { CallFollowUps.PARTY })
        log("답 처리: 항목 ${items.size}개")
        for (item in items) CallNotifier.show(app, app.callFollowUps.add(item))
        return Result.success()
    }
}
