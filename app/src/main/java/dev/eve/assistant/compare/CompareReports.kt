package dev.eve.assistant.compare

import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import dev.eve.assistant.data.CompareStore
import dev.eve.assistant.data.SecureSettings
import eve.core.chatClientFor
import eve.core.compare.CompareAsk
import eve.core.compare.CompareOutcome
import eve.core.compare.CompareReport
import eve.core.compare.CompareResearch
import eve.core.compare.CompareText
import eve.core.compare.CompareWriter
import eve.core.web.PageReader
import eve.core.web.TavilySearch
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient

private const val WORK = "compare_report"
private const val TAG = "compare"
private const val FAILED_ID = 0
private const val LIMIT_MS = 5 * 60_000L
/** 처음 한 번과, 앱이 죽었을 때 다시 한 번. */
private const val MAX_RUNS = 2

/** 비교 레포트: 말로 시키면 뒤에서 조사하고, 끝나면 저장하고 알린다. */
class CompareReports(private val app: EveApp, private val settings: SecureSettings) {
    val store by lazy { CompareStore(app, settings) }

    internal var research: () -> CompareResearch = {
        val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
        val client = chatClientFor(settings.baseUrl, settings.apiKey, settings.model, settings.fallbackModel)
        CompareResearch(
            TavilySearch(http, settings.tavilyKey), PageReader(http)::read, client, CompareWriter(client)::write,
            now = System::currentTimeMillis, id = { UUID.randomUUID().toString() },
        )
    }

    /** 조사를 걸어 두고 바로 답한다. */
    suspend fun start(ask: CompareAsk): String = withContext(Dispatchers.IO) {
        if (settings.tavilyKey.isBlank()) return@withContext "오류: 검색 키가 없음. 설정 > 웹 검색에서 Tavily 키를 넣어 달라고 안내해"
        if (store.book.value == null) return@withContext "오류: 비교 레포트 파일을 열 수 없음"
        val wm = WorkManager.getInstance(app)
        if (wm.getWorkInfosForUniqueWork(WORK).get().any { !it.state.isFinished })
            return@withContext "오류: 다른 비교를 아직 하는 중. 끝나면 알려준다고 안내해"
        val req = OneTimeWorkRequestBuilder<CompareWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(ask.toData())
        // 그 아래 버전은 급한 작업에 상시 알림이 필요하다.
        if (Build.VERSION.SDK_INT >= 31) req.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        wm.enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req.build()).result.get()
        "${ask.a}, ${ask.b} 비교를 시작했어요. 찾아보고 알려줄게요."
    }

    /** @param attempt 앞서 돌다 끊긴 횟수. */
    internal suspend fun work(ask: CompareAsk, attempt: Int) {
        if (attempt >= MAX_RUNS) return failed("하다가 자꾸 끊겨서 멈췄어요. 다시 시켜 주세요.")
        val out = try {
            withContext(Dispatchers.IO) { withTimeout(LIMIT_MS) { research().run(ask) }.also { if (it is CompareOutcome.Done) store.add(it.report) } }
        } catch (e: TimeoutCancellationException) {
            CompareOutcome.Failed("시간이 너무 오래 걸려 멈췄어요")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Compare", "비교 실패: ${e.javaClass.simpleName}") // 대상 이름과 글은 남기지 않는다
            CompareOutcome.Failed("예상 못 한 문제가 생겼어요")
        }
        when (out) {
            is CompareOutcome.Done -> {
                done(out.report)
                app.scope.launch { app.controller.announce(out.report.conclusion) } // 작업이 화면을 기다리지 않게
            }
            is CompareOutcome.Failed -> failed(out.why)
        }
    }

    /** 레포트와 그 알림을 지운다. */
    fun delete(id: String) {
        store.remove(id)
        VilleNotices.cancel(app, TAG, id.hashCode())
    }

    internal fun done(r: CompareReport) {
        val id = r.id.hashCode()
        val title = CompareText.title(r)
        val open = PendingIntent.getActivity(app, id, CompareReportActivity.intent(app, r.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        VilleNotices.post(app, VilleChannel.COMPARE, TAG, id,
            VilleNotices.builder(app, VilleChannel.COMPARE, title, r.conclusion, "비교 레포트가 나왔어요").setContentIntent(open),
            title, r.conclusion, listOf(VilleNotices.close(TAG, id), VilleNotices.press("레포트 보기", TAG, id, open)))
    }

    private fun failed(why: String) {
        val title = "비교를 못 끝냈어요"
        VilleNotices.post(app, VilleChannel.COMPARE, TAG, FAILED_ID,
            VilleNotices.builder(app, VilleChannel.COMPARE, title, why, title).setContentIntent(VilleNotices.openApp(app)),
            title, why, listOf(VilleNotices.close(TAG, FAILED_ID)))
    }
}

private fun CompareAsk.toData() = workDataOf("a" to a, "b" to b, "focus" to focus.toTypedArray(), "product" to product)

class CompareWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val d = inputData
        val ask = CompareAsk(
            d.getString("a") ?: return Result.failure(), d.getString("b") ?: return Result.failure(),
            d.getStringArray("focus").orEmpty().filterNotNull(), d.getBoolean("product", true),
        )
        (applicationContext as EveApp).compare.work(ask, runAttemptCount)
        return Result.success()
    }
}
