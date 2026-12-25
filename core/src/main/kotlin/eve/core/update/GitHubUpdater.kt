package eve.core.update

import eve.core.EveJson
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** size와 sha256은 받은 파일이 온전한지 확인할 값. 서버가 안 알려 주면 null. */
data class UpdateCandidate(val runNumber: Int, val url: String, val size: Long? = null, val sha256: String? = null)

sealed interface UpdateCheck {
    data class Available(val c: UpdateCandidate) : UpdateCheck
    data object UpToDate : UpdateCheck
    data class Error(val message: String) : UpdateCheck
}

private const val MSG_NOT_FOUND = "올라온 빌드를 찾지 못했어요. 저장소가 비공개면 GitHub 토큰이 필요해요"
private const val MSG_LIMIT = "GitHub가 잠시 요청을 막았어요. 한 시간쯤 뒤에 다시 시도해 주세요"
private const val MSG_NETWORK = "업데이트 서버에 연결하지 못했어요"
private const val MSG_NO_APK = "새 빌드에 APK가 없어요"
private const val MSG_CORRUPT = "받은 설치 파일이 깨졌어요. 다시 시도해 주세요"

private class HttpFail(override val message: String) : Exception(message)

/**
 * GitHub Releases의 최신 빌드(태그 `build-번호`, CI가 main에서 올린다)를 확인하고 APK를 받는다.
 * 공개 저장소면 토큰이 필요 없다. 토큰은 로그에 남기지 않는다.
 */
class GitHubUpdater(
    private val token: String = "",
    private val apiBase: String = "https://api.github.com",
    private val repo: String = "Koonyang/Project-EVE",
    private val http: OkHttpClient = DEFAULT_HTTP,
) {
    companion object {
        val DEFAULT_HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        private val TAG = Regex("build-(\\d+)")
    }

    private fun open(url: String, accept: String): Response {
        fun ask(auth: Boolean) = http.newCall(
            Request.Builder().url(url).header("Accept", accept)
                .apply { if (auth) header("Authorization", "Bearer ${token.trim()}") }.build(),
        ).execute()
        if (token.isBlank()) return ask(false)
        val r = ask(true)
        // 만료됐거나 권한이 좁은 토큰이 남아 있어도 공개 저장소는 토큰 없이 받을 수 있다.
        if (r.code !in setOf(401, 403, 404)) return r
        r.close()
        return ask(false)
    }

    private fun failFor(r: Response) = HttpFail(
        when (r.code) {
            401, 404 -> MSG_NOT_FOUND
            403, 429 -> MSG_LIMIT
            else -> "업데이트 확인 실패 (${r.code})"
        },
    )

    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.contentOrNull

    suspend fun check(currentVersion: Int): UpdateCheck = withContext(Dispatchers.IO) {
        try {
            val release = open("$apiBase/repos/$repo/releases/latest", "application/vnd.github+json").use { r ->
                if (!r.isSuccessful) throw failFor(r)
                EveJson.parseToJsonElement(r.body!!.string()).jsonObject
            }
            val number = TAG.matchEntire(release.text("tag_name").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                ?: return@withContext UpdateCheck.UpToDate
            if (number <= currentVersion) return@withContext UpdateCheck.UpToDate
            val apk = release["assets"]?.jsonArray.orEmpty().map { it.jsonObject }
                .firstOrNull { it.text("name").orEmpty().endsWith(".apk") }
            val url = apk?.text("url") ?: return@withContext UpdateCheck.Error(MSG_NO_APK)
            UpdateCheck.Available(
                UpdateCandidate(
                    number, url, apk["size"]?.jsonPrimitive?.longOrNull,
                    apk.text("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
                ),
            )
        } catch (e: HttpFail) {
            UpdateCheck.Error(e.message)
        } catch (e: IOException) {
            UpdateCheck.Error(MSG_NETWORK)
        } catch (e: Exception) {
            UpdateCheck.Error("업데이트 확인 실패")
        }
    }

    /** null이면 성공, 아니면 사용자에게 보일 오류. 크기나 해시가 다르면 설치하지 않게 지운다. */
    suspend fun downloadApk(c: UpdateCandidate, dest: File): String? = withContext(Dispatchers.IO) {
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            open(c.url, "application/octet-stream").use { r ->
                if (!r.isSuccessful) throw failFor(r)
                dest.outputStream().use { out ->
                    val input = r.body!!.byteStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sha.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            val hash = sha.digest().joinToString("") { "%02x".format(it) }
            if ((c.size != null && c.size != dest.length()) || (c.sha256 != null && c.sha256 != hash)) {
                dest.delete()
                MSG_CORRUPT
            } else null
        } catch (e: HttpFail) {
            e.message
        } catch (e: IOException) {
            dest.delete()
            MSG_NETWORK
        }
    }
}
