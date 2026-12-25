package eve.core

import eve.core.call.Redactor
import java.io.PrintWriter
import java.io.StringWriter
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** 앱이 꺼진 기록 한 건의 글. 번호·이메일 같은 개인정보는 가린다. */
object CrashLog {
    private const val MAX = 12_000

    fun format(at: ZonedDateTime, version: String, device: String, thread: String, error: Throwable, recent: List<String>): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        return build(at, version, device, "스레드: $thread\n\n$trace", recent)
    }

    /** 자바 예외 없이 꺼진 경우(음성 라이브러리 충돌, 응답 없음). */
    fun formatExit(at: ZonedDateTime, version: String, device: String, reason: String, detail: String): String =
        build(at, version, device, "$reason\n$detail", emptyList())

    private fun build(at: ZonedDateTime, version: String, device: String, body: String, recent: List<String>): String {
        val head = "${at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))} · 빌레 $version · $device"
        val tail = if (recent.isEmpty()) "" else "\n\n직전 기록:\n" + recent.joinToString("\n")
        // 원인은 맨 앞이나 마지막 Caused by에 있으므로 가운데를 줄인다.
        val room = MAX - head.length - tail.length
        val cut = if (body.length <= room) body else body.take(room / 2) + "\n… 줄임 …\n" + body.takeLast(room / 2)
        return head + "\n" + redactLines(cut + tail)
    }

    /** 스택의 "at 패키지.클래스(파일:줄)"은 그대로 두고 나머지 줄만 가린다. */
    private fun redactLines(text: String): String =
        text.lines().joinToString("\n") { if (it.trimStart().startsWith("at ")) it else Redactor.redact(it) }
}

/** 최근 기록 몇 줄만 들고 있는다. 여러 스레드에서 써도 된다. */
class RecentLines(private val max: Int = 40) {
    private val lines = ArrayDeque<String>()
    @Synchronized fun add(line: String) {
        lines.addLast(line.take(300))
        while (lines.size > max) lines.removeFirst()
    }
    @Synchronized fun all(): List<String> = lines.toList()
}
