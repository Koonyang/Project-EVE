package eve.core.aware

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class PatternsTest {
    @Test fun otp() = assertTrue(AwarePatterns.isOtp("[Web발신] 인증번호 [123456]를 입력하세요"))
    @Test fun otpWinsOverDate() = assertFalse(AwarePatterns.hasActionableHint("인증번호 482913 (12/24 19:00까지 유효)"))
    @Test fun dateTime() = assertTrue(AwarePatterns.hasSchedule("12월 24일 저녁 7시 강남역"))
    @Test fun relativeDate() = assertTrue(AwarePatterns.hasSchedule("내일 오후 3시 회의"))
    @Test fun slashDate() = assertTrue(AwarePatterns.hasSchedule("12/24 19:00 모임"))
    @Test fun weekday() = assertTrue(AwarePatterns.hasSchedule("다음 주 금요일 2시에 봐"))
    @Test fun dateOnlyNotSchedule() = assertFalse(AwarePatterns.hasSchedule("2024.03.01 가입"))
    @Test fun address() = assertTrue(AwarePatterns.hasActionableHint("서울 강남구 테헤란로 123"))
    @Test fun phone() = assertTrue(AwarePatterns.hasActionableHint("문의 1588-1234"))
    @Test fun plain() = assertFalse(AwarePatterns.hasActionableHint("ㅋㅋ 그거 웃기다"))
    @Test fun number() = assertTrue(AwarePatterns.looksLikeNumber("010-1234-5678") && AwarePatterns.looksLikeNumber("#1588 1234") && !AwarePatterns.looksLikeNumber("엄마"))
}
