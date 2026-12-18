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
    @Test fun otpCodeFirst() = assertTrue(AwarePatterns.isOtp("[123456] 쿠팡 인증번호입니다. 12/18 14:05까지"))
    @Test fun otpEnglishCodeFirst() = assertTrue(AwarePatterns.isOtp("G-123456 is your Google verification code"))
    @Test fun otpYourCodeIs() = assertTrue(AwarePatterns.isOtp("Your code is 482913"))
    @Test fun otpKoreanCode() = assertTrue(AwarePatterns.isOtp("카카오 코드 [4829]"))
}
