package eve.core.update

import eve.core.EveJson
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

data class UpdateCandidate(val runNumber: Int, val artifactUrl: String)

sealed interface UpdateCheck {
    data class Available(val c: UpdateCandidate) : UpdateCheck
    data object UpToDate : UpdateCheck
    data class Error(val message: String) : UpdateCheck
}

private const val MSG_NO_TOKEN = "GitHub 토큰을 먼저 입력해 주세요"
private const val MSG_AUTH = "GitHub 토큰이 만료됐거나 권한이 없어요. Actions 읽기 권한 토큰인지 확인해 주세요"
private const val MSG_EXPIRED = "새 빌드 파일이 만료됐거나 없어요. PC로 업데이트해 주세요"
private const val MSG_NETWORK = "업데이트 서버에 연결하지 못했어요"
private const val MSG_NO_APK = "빌드 파일 안에 APK가 없어요"
private const val MSG_CORRUPT = "받은 빌드 파일이 깨졌어요. 다시 시도해 주세요"

private class HttpFail(override val message: String) : Exception(message)

/** GitHub Actions의 마지막 성공 빌드를 확인하고 APK를 받는다. 토큰은 로그에 남기지 않는다. */
class GitHubUpdater(
    private val token: String,
    private val apiBase: String = "https://api.github.com",
    private val repo: String = "Koonyang/Project-EVE",
    private val branch: String = "main",
    private val workflow: String = "android.yml",
    private val artifactName: String = "eve-debug-apk",
    private val http: OkHttpClient = DEFAULT_HTTP,
) {
    companion object {
        val DEFAULT_HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private fun request(url: String) = Request.Builder().url(url)
        .header("Authorization", "Bearer ${token.trim()}")
        .header("Accept", "application/vnd.github+json")
        .build()

    /** 비공개 저장소는 권한이 없으면 404를 주므로, 확인 단계의 404는 토큰 문제로 본다. */
    private fun failFor(r: Response, download: Boolean = false): HttpFail = HttpFail(
        when (r.code) {
            401, 403 -> MSG_AUTH
            404 -> if (download) MSG_EXPIRED else MSG_AUTH
            410 -> MSG_EXPIRED
            else -> "업데이트 확인 실패 (${r.code})"
        },
    )

    private fun getJson(url: String): JsonObject = http.newCall(request(url)).execute().use { r ->
        if (!r.isSuccessful) throw failFor(r)
        EveJson.parseToJsonElement(r.body!!.string()).jsonObject
    }

    suspend fun check(currentVersion: Int): UpdateCheck {
        if (token.isBlank()) return UpdateCheck.Error(MSG_NO_TOKEN)
        return withContext(Dispatchers.IO) {
            try {
                val runs = getJson("$apiBase/repos/$repo/actions/workflows/$workflow/runs?branch=$branch&status=success&per_page=1")
                val run = runs["workflow_runs"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@withContext UpdateCheck.UpToDate
                val number = run["run_number"]?.jsonPrimitive?.intOrNull ?: return@withContext UpdateCheck.UpToDate
                if (number <= currentVersion) return@withContext UpdateCheck.UpToDate
                val id = run["id"]?.jsonPrimitive?.longOrNull ?: return@withContext UpdateCheck.Error(MSG_EXPIRED)
                val arts = getJson("$apiBase/repos/$repo/actions/runs/$id/artifacts")["artifacts"]?.jsonArray.orEmpty()
                val art = arts.map { it.jsonObject }.firstOrNull {
                    it["name"]?.jsonPrimitive?.content == artifactName && it["expired"]?.jsonPrimitive?.booleanOrNull != true
                }
                val url = art?.get("archive_download_url")?.jsonPrimitive?.content ?: return@withContext UpdateCheck.Error(MSG_EXPIRED)
                UpdateCheck.Available(UpdateCandidate(number, url))
            } catch (e: HttpFail) {
                UpdateCheck.Error(e.message)
            } catch (e: IOException) {
                UpdateCheck.Error(MSG_NETWORK)
            } catch (e: Exception) {
                UpdateCheck.Error("업데이트 확인 실패")
            }
        }
    }

    /**
     * null이면 성공. zip의 첫 .apk를 dest에 쓴다.
     * zip을 파일로 받은 뒤 중앙 디렉터리로 읽는다. 스트림(ZipInputStream)은 Actions가 만드는
     * 무압축+데이터 서술자 항목을 못 읽고, 안드로이드에선 빈 파일을 내놔 설치가 "깨진 파일"로 실패했다.
     */
    suspend fun downloadApk(c: UpdateCandidate, dest: File): String? = withContext(Dispatchers.IO) {
        val tmp = File(dest.path + ".zip")
        try {
            http.newCall(request(c.artifactUrl)).execute().use { r ->
                if (!r.isSuccessful) throw failFor(r, download = true)
                tmp.outputStream().use { r.body!!.byteStream().copyTo(it) }
            }
            ZipFile(tmp).use { zip ->
                val e = zip.entries().asSequence().firstOrNull { !it.isDirectory && it.name.endsWith(".apk") }
                    ?: return@withContext MSG_NO_APK
                // ZipFile은 읽기 끝에서 CRC를 검사한다(불일치면 ZipException).
                zip.getInputStream(e).use { input -> dest.outputStream().use { input.copyTo(it) } }
                if (e.size >= 0 && dest.length() != e.size) return@withContext MSG_CORRUPT
            }
            null
        } catch (e: HttpFail) {
            e.message
        } catch (e: ZipException) {
            MSG_CORRUPT
        } catch (e: IOException) {
            MSG_NETWORK
        } finally {
            tmp.delete()
        }
    }
}
