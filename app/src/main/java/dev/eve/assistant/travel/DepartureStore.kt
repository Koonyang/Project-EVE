package dev.eve.assistant.travel

import android.content.Context
import dev.eve.assistant.data.SecureSettings
import eve.core.EveJson
import eve.core.travel.DepartureBook
import java.io.File

/** 출발 알림 예약과 오늘 조회 횟수. 일정·장소가 들어 있어 키스토어 키로 암호화한다. 현재 위치는 담지 않는다. */
class DepartureStore(context: Context, private val settings: SecureSettings) {
    private val file = File(context.applicationContext.filesDir, "departures.enc")
    private var cached: DepartureBook? = null

    @Synchronized fun load(): DepartureBook = cached ?: read().also { cached = it }

    private fun read(): DepartureBook {
        val raw = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() ?: return DepartureBook()
        val json = settings.unseal(raw) ?: return DepartureBook()
        return runCatching { EveJson.decodeFromString(DepartureBook.serializer(), json) }.getOrDefault(DepartureBook())
    }

    /** 기능이 꺼져 있으면 예약은 버리고 조회 횟수만 남긴다. */
    @Synchronized fun save(b: DepartureBook) {
        val next = if (settings.departureEnabled) b else b.copy(trips = emptyList(), asked = emptyList())
        cached = next
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(settings.seal(EveJson.encodeToString(DepartureBook.serializer(), next)))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}
