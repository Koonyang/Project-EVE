package dev.eve.assistant.axiom

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.eve.assistant.EveApp
import eve.core.EveJson
import eve.core.axiom.AxiomFeature
import eve.core.axiom.AxiomJob
import eve.core.axiom.AxiomMode
import eve.core.axiom.AxiomRejected
import eve.core.axiom.AxiomUnavailable
import eve.core.axiom.OutboxItem
import eve.core.axiom.Suggestions
import eve.core.axiom.UsageEvent
import eve.core.axiom.effectiveMode
import eve.core.axiom.healthAfterWaking
import eve.core.memory.Memories
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val WORK_NAME = "axiom_sync"
private const val DAY_MS = 24L * 3600 * 1000

/** 엑시옴을 설정했으면 6시간마다(와이파이+충전 중) 동기화, 아니면 취소. */
fun scheduleAxiomSync(context: Context, configured: Boolean) {
    val wm = WorkManager.getInstance(context)
    if (!configured) {
        wm.cancelUniqueWork(WORK_NAME)
        return
    }
    val req = PeriodicWorkRequestBuilder<AxiomSyncWorker>(6, TimeUnit.HOURS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresCharging(true).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
        .build()
    wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
}

/** 엑시옴과 주고받는 백그라운드 작업. 실패해도 앱의 다른 기능에는 영향 없음. */
class AxiomSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as EveApp
        val settings = app.settings
        if (!settings.axiomConfigured) return Result.success()
        val repo = app.axiom
        val client = repo.client
        return try {
            val health = client.healthAfterWaking()
            fun mode(f: AxiomFeature) = effectiveMode(settings.axiomMode(f), health, f)
            val now = System.currentTimeMillis()
            val state = repo.state()
            fun queued(f: AxiomFeature) = repo.outbox().any { it.kind == f.wire } || f in state.pendingJobs.values

            if (!settings.usageLogEnabled) repo.dropQueued(AxiomFeature.ROUTINE_SUGGEST.wire)
            if (settings.usageLogEnabled && mode(AxiomFeature.ROUTINE_SUGGEST) != AxiomMode.OFF && !queued(AxiomFeature.ROUTINE_SUGGEST)) {
                val events = repo.usage()
                val failures = repo.failures()
                if (events.isNotEmpty() || failures.isNotEmpty()) {
                    val payload = buildJsonObject {
                        put("events", EveJson.encodeToJsonElement(ListSerializer(UsageEvent.serializer()), events))
                        // 루틴 재생·화면 조작 실패(서버가 모르면 무시). 고칠 방법 제안에 쓴다.
                        put("failures", EveJson.encodeToJsonElement(ListSerializer(eve.core.axiom.FailureEvent.serializer()), failures))
                    }
                    enqueue(repo, AxiomFeature.ROUTINE_SUGGEST, payload, now)
                }
            }

            val book = app.controller.memory.book.value
            if (mode(AxiomFeature.MEMORY_TIDY) != AxiomMode.OFF && !queued(AxiomFeature.MEMORY_TIDY) && book.items.size > 1) {
                val payload = buildJsonObject {
                    put("items", JsonArray(book.items.map { i ->
                        buildJsonObject { put("id", i.id); put("topic", i.topic.name.lowercase()); put("text", i.text) }
                    }))
                }
                enqueue(repo, AxiomFeature.MEMORY_TIDY, payload, now)
            }

            var unavailable = false
            // 백업이 실패해도 나머지 단계는 계속한다.
            if (mode(AxiomFeature.BACKUP) != AxiomMode.OFF && (state.lastBackupAt ?: 0) + DAY_MS <= now) {
                try {
                    client.backup(Memories.encode(book))
                    repo.updateState { it.copy(lastBackupAt = now) }
                } catch (e: AxiomRejected) {
                    repo.updateState { it.copy(lastBackupAt = now) } // 거절된 백업은 하루 뒤에 다시
                } catch (e: AxiomUnavailable) {
                    unavailable = true
                }
            }

            for (item in repo.outbox()) {
                val job = runCatching { EveJson.decodeFromString(AxiomJob.serializer(), item.payload) }.getOrNull()
                val feature = AxiomFeature.entries.firstOrNull { it.wire == item.kind }
                if (job == null || feature == null) { repo.removeFromOutbox(item.id); continue }
                try {
                    val id = client.submit(job)
                    repo.removeFromOutbox(item.id)
                    repo.updateState { it.copy(pendingJobs = it.pendingJobs + (id to feature)) }
                } catch (e: AxiomRejected) {
                    repo.removeFromOutbox(item.id) // 서버가 거절한 작업은 다시 보내지 않는다
                } catch (e: AxiomUnavailable) {
                    unavailable = true
                    break
                }
            }

            for ((id, feature) in repo.state().pendingJobs) {
                val r = try {
                    client.result(id) ?: continue
                } catch (e: AxiomRejected) {
                    eve.core.axiom.AxiomResult("failed")
                } catch (e: AxiomUnavailable) {
                    unavailable = true
                    break
                }
                if (r.status == "done") {
                    val found = when (feature) {
                        AxiomFeature.ROUTINE_SUGGEST -> Suggestions.withoutExisting(
                            Suggestions.parseRoutineResult(r.result, now), app.routines.routines.value, ::appLabel)
                        AxiomFeature.MEMORY_TIDY -> Suggestions.parseMemoryTidyResult(r.result, now)
                        else -> emptyList()
                    }
                    found.forEach(repo::offer)
                }
                repo.updateState { it.copy(pendingJobs = it.pendingJobs - id) }
            }

            if (unavailable) return Result.retry()
            repo.updateState { it.copy(lastSyncAt = now) }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AxiomUnavailable) {
            Result.retry()
        } catch (e: Exception) {
            // 앱 쪽 버그로 무한 재시도하지 않도록 이번 회차는 끝낸다.
            Result.success()
        }
    }

    private fun appLabel(pkg: String): String? = runCatching {
        val pm = applicationContext.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    private fun enqueue(repo: AxiomRepository, f: AxiomFeature, payload: kotlinx.serialization.json.JsonElement, now: Long) {
        val job = AxiomJob(f.wire, payload = payload)
        repo.enqueue(OutboxItem(UUID.randomUUID().toString(), f.wire, now, EveJson.encodeToString(AxiomJob.serializer(), job)))
    }
}
