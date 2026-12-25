package dev.eve.assistant

import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CrashStoreTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val before = Thread.getDefaultUncaughtExceptionHandler()

    @After fun tearDown() = Thread.setDefaultUncaughtExceptionHandler(before)

    @Test fun crashIsSavedAndStillPassedOn() {
        var passed: Throwable? = null
        Thread.setDefaultUncaughtExceptionHandler { _, e -> passed = e }
        val store = CrashStore(app).also { it.install() }
        store.recent.add("도구 호출: call")
        val e = IllegalStateException("펑")
        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), e)
        assertEquals<Throwable?>(e, passed, "시스템이 앱을 끄도록 넘긴다")
        val log = store.all().single()
        assertTrue("펑" in log && "도구 호출: call" in log && "CrashStoreTest" in log)
        store.clear()
        assertEquals(emptyList(), store.all())
    }
}
