package dev.eve.assistant.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.ContactsContract.CommonDataKinds.Phone
import dev.eve.assistant.EveApp
import dev.eve.assistant.data.TalkFile
import dev.eve.assistant.exec.Launcher
import eve.core.voice.Heard
import eve.core.voice.KnownName
import eve.core.voice.KnownNames
import eve.core.voice.SearchedNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 음성 인식이 틀리기 쉬운, 이 폰의 이름들. 인식기에 미리 알려 주고, 잘못 들었을 때 소리로 찾는다. */
class Vocabulary(private val app: EveApp) {
    private val file = TalkFile(app, app.settings, "searched.enc")
    private val searched by lazy { file.read().orEmpty().lines().filter { it.isNotBlank() }.toMutableList() }
    @Volatile private var apps = emptyList<String>()
    @Volatile private var people = emptyList<String>()
    @Volatile private var loadedAt = 0L

    /** 말하기 창이 열리거나 이름을 불렀을 때. 오래됐으면 뒤에서 새로 읽는다. */
    fun refresh() {
        val now = SystemClock.elapsedRealtime()
        if (loadedAt != 0L && now - loadedAt < FRESH_MS) return
        loadedAt = now
        app.scope.launch(Dispatchers.IO) {
            apps = runCatching { Launcher(app) {}.apps().map { it.label } }.getOrDefault(apps)
            people = runCatching { contactNames() }.getOrDefault(people)
        }
    }

    /** 연락처를 뺀 이름. 연락처는 find_contact가 따로 소리로 찾고 먼저 물어본다. */
    private fun names(): List<KnownName> =
        app.routines.routines.value.flatMap { r -> (r.triggers + r.name).map { KnownName(it, "루틴") } } +
            app.perks.book.value?.perks.orEmpty().map { KnownName(it.name, "혜택") } +
            (if (app.settings.talkMemoryEnabled) synchronized(this) { searched.toList() } else emptyList()).map { KnownName(it, "전에 찾은 말") } +
            apps.map { KnownName(it, "앱") }

    /** 연락처 이름은 폰 안에서만 도는 인식기([onDevice])에만 준다. 다른 인식기는 서버로 보낼 수 있다. */
    fun hints(onDevice: Boolean): List<String> = runCatching {
        KnownNames.hints(listOf(app.settings.assistantName) + names().map { it.name } + if (onDevice) people else emptyList())
    }.getOrDefault(emptyList())

    suspend fun note(heard: Heard, private: Boolean): String = withContext(Dispatchers.Default) {
        heard.note(if (private) runCatching { KnownNames.near(heard, names()) }.getOrDefault(emptyList()) else emptyList())
    }

    fun learn(query: String, heard: Heard?) = synchronized(this) {
        val next = SearchedNames.learn(searched, query, heard)
        if (next == searched) return@synchronized
        searched.clear()
        searched += next
        runCatching { file.write(next.joinToString("\n")) }
        Unit
    }

    private fun contactNames(): List<String> {
        if (app.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        return app.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME), null, null, "${Phone.STARRED} DESC, ${Phone.DISPLAY_NAME}")
            ?.use { c -> generateSequence { if (c.moveToNext()) c.getString(0).orEmpty() else null }.distinct().toList() }.orEmpty()
    }

    private companion object {
        const val FRESH_MS = 10 * 60_000L
    }
}
