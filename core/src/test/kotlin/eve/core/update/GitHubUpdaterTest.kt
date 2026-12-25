package eve.core.update

import java.io.File
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class GitHubUpdaterTest {
    private val server = MockWebServer()
    private fun updater(token: String = "") = GitHubUpdater(token, apiBase = server.url("/").toString().trimEnd('/'))

    @AfterEach fun tearDown() = server.shutdown()

    private val asset = """{"name":"app-release.apk","url":"URL","size":3,"digest":"sha256:ABCD"}"""
    private fun release(tag: String = "build-60", assets: String = asset) =
        MockResponse().setBody("""{"tag_name":"$tag","assets":[$assets]}""")

    @Test fun availableWhenNewerWithoutToken() = runTest {
        server.enqueue(release())
        assertEquals(UpdateCheck.Available(UpdateCandidate(60, "URL", 3, "abcd")), updater().check(55))
        val r = server.takeRequest()
        assertEquals("/repos/Koonyang/Project-EVE/releases/latest", r.path)
        assertNull(r.getHeader("Authorization"))
    }

    @Test fun upToDateWhenSameOrOlder() = runTest {
        server.enqueue(release())
        assertEquals(UpdateCheck.UpToDate, updater().check(60))
        server.enqueue(release())
        assertEquals(UpdateCheck.UpToDate, updater().check(61))
    }

    @Test fun otherTagsAreIgnored() = runTest {
        server.enqueue(release(tag = "v99"))
        assertEquals(UpdateCheck.UpToDate, updater().check(1))
    }

    @Test fun missingDigestIsFine() = runTest {
        server.enqueue(release(assets = """{"name":"a.txt","url":"X"},{"name":"b.apk","url":"URL","digest":null}"""))
        assertEquals(UpdateCheck.Available(UpdateCandidate(60, "URL")), updater().check(1))
    }

    @Test fun releaseWithoutApk() = runTest {
        server.enqueue(release(assets = ""))
        assertIs<UpdateCheck.Error>(updater().check(1))
    }

    /** 만료된 토큰이 남아 있어도 공개 저장소면 토큰 없이 다시 물어 업데이트가 된다. */
    @Test fun expiredTokenFallsBackToNoToken() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(release())
        assertIs<UpdateCheck.Available>(updater("old").check(1))
        assertEquals("Bearer old", server.takeRequest().getHeader("Authorization"))
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test fun notFoundAndLimitMessages() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        assertTrue("찾지 못했어요" in assertIs<UpdateCheck.Error>(updater().check(1)).message)
        server.enqueue(MockResponse().setResponseCode(403))
        assertTrue("한 시간쯤" in assertIs<UpdateCheck.Error>(updater().check(1)).message)
    }

    private fun candidate(size: Long? = 3, sha: String? = sha("APK")) = UpdateCandidate(60, server.url("/apk").toString(), size, sha)
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test fun downloadsAndVerifies(@TempDir dir: File) = runTest {
        server.enqueue(MockResponse().setBody("APK"))
        val dest = File(dir, "u.apk")
        assertNull(updater().downloadApk(candidate(), dest))
        assertEquals("APK", dest.readText())
        assertEquals("application/octet-stream", server.takeRequest().getHeader("Accept"))
    }

    /** 파일은 다른 서버(저장소)에서 받는다. 그 서버로 토큰이 새면 안 된다. */
    @Test fun tokenIsNotSentToFileHost(@TempDir dir: File) = runTest {
        MockWebServer().use { files ->
            files.enqueue(MockResponse().setBody("APK"))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", files.url("/f")))
            assertNull(updater("t").downloadApk(candidate(), File(dir, "u.apk")))
            assertEquals("Bearer t", server.takeRequest().getHeader("Authorization"))
            assertNull(files.takeRequest().getHeader("Authorization"))
        }
    }

    @Test fun damagedFileIsThrownAway(@TempDir dir: File) = runTest {
        val dest = File(dir, "u.apk")
        for (c in listOf(candidate(size = 4), candidate(sha = sha("다른 파일")))) {
            server.enqueue(MockResponse().setBody("APK"))
            assertEquals("받은 설치 파일이 깨졌어요. 다시 시도해 주세요", updater().downloadApk(c, dest))
            assertFalse(dest.exists())
        }
    }
}
