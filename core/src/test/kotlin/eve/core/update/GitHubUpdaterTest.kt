package eve.core.update

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class GitHubUpdaterTest {
    private val server = MockWebServer()
    private fun base() = server.url("/").toString().trimEnd('/')
    private fun updater(token: String = "t") = GitHubUpdater(token, apiBase = base())

    @AfterEach fun tearDown() = server.shutdown()

    private val runs60 = """{"workflow_runs":[{"id":9,"run_number":60}]}"""

    @Test fun availableWhenNewer() = runTest {
        server.enqueue(MockResponse().setBody(runs60))
        server.enqueue(MockResponse().setBody("""{"artifacts":[{"name":"eve-debug-apk","expired":false,"archive_download_url":"URL"}]}"""))
        assertEquals(UpdateCheck.Available(UpdateCandidate(60, "URL")), updater().check(55))
        val first = server.takeRequest()
        assertTrue(first.path!!.contains("status=success"))
        assertTrue(first.path!!.contains("workflows/android.yml/runs"))
        assertEquals("Bearer t", first.getHeader("Authorization"))
        assertTrue(server.takeRequest().path!!.contains("/actions/runs/9/artifacts"))
    }

    @Test fun upToDateWhenSameOrOlder() = runTest {
        server.enqueue(MockResponse().setBody("""{"workflow_runs":[{"id":9,"run_number":55}]}"""))
        assertEquals(UpdateCheck.UpToDate, updater().check(55))
        assertEquals(1, server.requestCount)
    }

    @Test fun blankTokenError() = runTest {
        assertEquals(UpdateCheck.Error("GitHub 토큰을 먼저 입력해 주세요"), updater(" ").check(1))
    }

    @Test fun unauthorizedMessage() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(UpdateCheck.Error("GitHub 토큰이 만료됐거나 권한이 없어요. Actions 읽기 권한 토큰인지 확인해 주세요"), updater().check(1))
    }

    @Test fun expiredArtifactMessage() = runTest {
        server.enqueue(MockResponse().setBody(runs60))
        server.enqueue(MockResponse().setBody("""{"artifacts":[{"name":"eve-debug-apk","expired":true,"archive_download_url":"URL"}]}"""))
        assertEquals(UpdateCheck.Error("새 빌드 파일이 만료됐거나 없어요. PC로 업데이트해 주세요"), updater().check(1))
    }

    private fun zip(name: String, body: String): Buffer {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { it.putNextEntry(ZipEntry(name)); it.write(body.toByteArray()); it.closeEntry() }
        return Buffer().write(bos.toByteArray())
    }

    @Test fun downloadExtractsApk(@TempDir dir: File) = runTest {
        server.enqueue(MockResponse().setBody(zip("app-debug.apk", "APK")))
        val dest = File(dir, "u.apk")
        assertNull(updater().downloadApk(UpdateCandidate(60, server.url("/zip").toString()), dest))
        assertEquals("APK", dest.readText())
    }

    @Test fun downloadNoApk(@TempDir dir: File) = runTest {
        server.enqueue(MockResponse().setBody(zip("readme.txt", "x")))
        assertEquals("빌드 파일 안에 APK가 없어요", updater().downloadApk(UpdateCandidate(60, server.url("/zip").toString()), File(dir, "u.apk")))
    }

    @Test fun downloadGoneArtifactMessage(@TempDir dir: File) = runTest {
        server.enqueue(MockResponse().setResponseCode(410))
        assertEquals("새 빌드 파일이 만료됐거나 없어요. PC로 업데이트해 주세요",
            updater().downloadApk(UpdateCandidate(60, server.url("/zip").toString()), File(dir, "u.apk")))
    }
}
