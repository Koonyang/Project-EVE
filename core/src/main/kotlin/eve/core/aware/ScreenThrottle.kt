package eve.core.aware

import java.security.MessageDigest

/** 같은 글 다시 보내지 않기 + 앱별 AI 호출 횟수 제한. 글 대신 해시만, 메모리에만 둔다. */
class ScreenThrottle(private val maxSeen: Int = 50, private val perAppMs: Long = 60_000) {
    private val seen = object : LinkedHashMap<String, Unit>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > maxSeen
    }
    private val last = HashMap<String, Long>()

    /** 이미 본 글이면 true. 처음이면 기록하고 false. */
    @Synchronized fun seen(key: String): Boolean {
        val h = hash(key)
        if (seen.containsKey(h)) { seen[h]; return true }
        seen[h] = Unit
        return false
    }

    /** 이미 본 글인지 묻기만 한다(기록 안 함). */
    @Synchronized fun known(key: String): Boolean = seen.containsKey(hash(key))

    /** [allow]가 true가 될 때까지 남은 시간. */
    @Synchronized fun waitMs(key: String, nowMs: Long): Long =
        last[key]?.let { (it + perAppMs - nowMs).coerceIn(0, perAppMs) } ?: 0

    /** 이 앱에서 지금 AI를 불러도 되면 true(그때만 시각을 기록). */
    @Synchronized fun allow(pkg: String, nowMs: Long): Boolean {
        val prev = last[pkg]
        if (prev != null && nowMs - prev < perAppMs) return false
        last[pkg] = nowMs
        return true
    }

    private fun hash(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).copyOf(16).joinToString("") { "%02x".format(it) }
}
