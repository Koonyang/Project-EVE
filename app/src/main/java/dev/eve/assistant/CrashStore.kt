package dev.eve.assistant

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import eve.core.CrashLog
import eve.core.RecentLines
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** 앱이 꺼진 기록을 폰 안에만 남긴다. 설정 > 업데이트에서 보고 복사할 수 있다. */
class CrashStore(private val app: Context) {
    private val dir = File(app.filesDir, "crash")
    private val prefs = app.getSharedPreferences("eve_crash", Context.MODE_PRIVATE)
    val recent = RecentLines()

    fun install() {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { save(CrashLog.format(ZonedDateTime.now(), VERSION, DEVICE, t.name, e, recent.all())) }
            next?.uncaughtException(t, e)
        }
        if (Build.VERSION.SDK_INT >= 30) Thread { runCatching { collectExits() }.onFailure { Log.w("EveCrash", "종료 기록 확인 실패", it) } }.start()
    }

    /** 자바 예외로 안 잡히는 종료(음성 라이브러리 충돌, 응답 없음)를 다음에 켜질 때 시스템 기록에서 가져온다. */
    @androidx.annotation.RequiresApi(30)
    private fun collectExits() {
        val seen = prefs.getLong("lastExit", 0L)
        val exits = app.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 10).filter { it.timestamp > seen }
        for (x in exits.sortedBy { it.timestamp }) {
            val reason = when (x.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "네이티브 라이브러리 충돌"
                ApplicationExitInfo.REASON_ANR -> "응답 없음(ANR)"
                else -> continue
            }
            // 네이티브 충돌의 추적 파일은 글이 아니라서(protobuf) ANR만 읽는다.
            val trace = if (x.reason == ApplicationExitInfo.REASON_ANR) {
                x.traceInputStream?.bufferedReader()?.useLines { it.take(200).joinToString("\n") }
            } else null
            val at = Instant.ofEpochMilli(x.timestamp).atZone(ZoneId.systemDefault())
            save(CrashLog.formatExit(at, VERSION, DEVICE, reason, listOfNotNull(x.description, trace).joinToString("\n")), x.timestamp)
        }
        exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("lastExit", it).apply() }
    }

    @Synchronized private fun save(text: String, at: Long = System.currentTimeMillis()) {
        dir.mkdirs()
        File(dir, "$at.txt").writeText(text)
        files().drop(KEEP).forEach { it.delete() }
    }

    /** 최신순. */
    private fun files(): List<File> =
        dir.listFiles().orEmpty().filter { it.extension == "txt" }.sortedByDescending { it.nameWithoutExtension.toLongOrNull() ?: 0L }

    fun all(): List<String> = files().mapNotNull { f -> runCatching { f.readText() }.getOrNull() }

    fun clear() = files().forEach { it.delete() }

    private companion object {
        const val KEEP = 10
        val VERSION = "${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})"
        val DEVICE = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"
    }
}
