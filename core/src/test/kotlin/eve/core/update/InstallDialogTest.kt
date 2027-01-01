package eve.core.update

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class InstallDialogTest {
    private val pkg = "com.google.android.packageinstaller"

    @Test fun blockedWindow() {
        assertTrue(InstallDialog.blocked(pkg, listOf("출처를 알 수 없는 앱 차단됨", "보안 위험 자동 차단 기능이 이 앱의 설치를 차단했습니다.", "확인")))
        assertTrue(InstallDialog.blocked("com.samsung.android.rampart", listOf("Unknown app blocked", "Auto Blocker stopped this install", "OK")))
    }

    @Test fun ordinaryInstallWindowIsNot() {
        assertFalse(InstallDialog.blocked(pkg, listOf("빌레", "이 앱을 업데이트하시겠습니까?", "취소", "업데이트")))
        assertFalse(InstallDialog.blocked(pkg, listOf("자동 차단을 켜면 더 안전합니다", "취소", "무시하고 설치")))
        assertFalse(InstallDialog.blocked("com.android.chrome", listOf("자동 차단 끄는 법")))
    }
}
