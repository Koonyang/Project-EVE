# 빌레 1.5단계 (이름 호출·핸즈프리·잠금 보안) 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 화면 꺼짐 + 집 와이파이 아님일 때 등록한 "빌레" 음성으로 호출, 잠금화면 위에서 손 안 대고 명령, 목소리 인증·말투 암호·즐겨찾기로 잠금 상태 보안.

**Architecture:** 판정 로직(말투, 예/아니오, 잠금 정책, 대기 조건, 호출어 매칭, fbank, 화자 판정)은 `:core`에 순수 Kotlin으로 두고 테스트. 안드로이드 쪽은 ONNX Runtime으로 모델 실행, 상시 대기 서비스(WakeService), 잠금화면 위 핸즈프리 화면(HandsFreeActivity).

**Tech Stack:** 기존 + `com.microsoft.onnxruntime:onnxruntime-android:1.20.0`; 모델: openWakeWord v0.5.1 `melspectrogram.onnx`/`embedding_model.onnx`(assets), sherpa-onnx `3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx`(런타임 다운로드).

**Spec:** `docs/superpowers/specs/2026-12-11-ville-hands-free-design.md`

## Global Constraints
- 이름: AI·앱 라벨·창 제목 기본 "빌레". 패키지 `dev.eve.assistant`, 모듈 `eve.core` 유지.
- 말투 어미 기본 `["렴", "거라", "하라"]`, 문장 끝(공백·문장부호 제외) 기준.
- 대기 조건: 기능 켜짐 AND 화면 꺼짐 AND 집 SSID 아님.
- 호출어: 템플릿 코사인 ≥ 임계값(기본 0.70) 연속 2프레임, 트리거 후 25프레임(2초) 무시. 프레임 = 1280샘플(80ms) @16kHz.
- 화자: 80-bin kaldi fbank(25ms/10ms, povey 창, preemph 0.97, dither 0, 평균 정규화) → CAM++ 192차원, 코사인 ≥ 임계값(기본 0.45).
- 핸즈프리 화면 무응답 8초 후 닫기.
- 모델 URL:
  - `https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/melspectrogram.onnx`
  - `https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/embedding_model.onnx`
  - `https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx`

## Review Focus
1. 잠금 상태에서 목소리 미인증 사용자가 문자·전화를 시도 → 절대 실행 안 되고 잠금 해제 요청 (Task 2 정책 테스트).
2. 짧은 말("엄마 문자 늦어")이 말투 암호를 통과하지 않음 (Task 1 테스트).
3. SSID가 `"집"`(따옴표 포함)·`<unknown ssid>`·null로 들어옴 → 정규화 후 올바른 판정 (Task 3 테스트).
4. 호출어 한 번 말했는데 연속 트리거 → 쿨다운으로 1회만 (Task 4 테스트).
5. 예/아니오 판정에서 "아니 보내"처럼 섞인 말 → 부정 우선, 애매하면 null(=취소) (Task 1 테스트).

---

### Task 1: 이름·프롬프트, 말투 판정, 예/아니오 판정

**Files:** Modify `core/src/main/kotlin/eve/core/SystemPrompt.kt`, `Agent.kt`; Create `core/src/main/kotlin/eve/core/Speech.kt`; Test `core/src/test/kotlin/eve/core/SpeechTest.kt`, `AgentTest.kt`

**Interfaces — Produces:**
- `const val DEFAULT_NAME = "빌레"`; `fun systemPrompt(now: ZonedDateTime, locale: Locale, name: String = DEFAULT_NAME): String` — "너는 … AI 비서 $name야", 짧은 단어 명령 지시("사용자는 '시간', '언제 알람'처럼 단어로 짧게 말할 때가 많다. 의도를 추측해 처리하고 꼭 필요한 정보만 짧게 되물어라") 포함.
- `Agent(..., name: String = DEFAULT_NAME)`.
- `val DEFAULT_STYLE_ENDINGS = listOf("렴", "거라", "하라")`; `fun matchesStyle(text: String, endings: List<String> = DEFAULT_STYLE_ENDINGS): Boolean`
- `fun parseYesNo(text: String): Boolean?` — 부정 단어(아니, 아냐, 취소, 하지마, 됐어, 그만) 하나라도 있으면 false; 긍정(응, 어, 네, 예, 그래, 좋아, 보내, 걸어, 해, 실행, 그리하라, 그렇게 하라) 있으면 true; 없으면 null.

- [ ] **Step 1: 실패 테스트** `SpeechTest`:
  - `styleAccepts`: "엄마한테 문자 보내렴", "보내거라.", "그리하라", "보내도록 하라!" → true
  - `styleRejects`: "보내라", "해라", "엄마 문자 늦어", "하라고 했어", "" → false
  - `customEndings`: `matchesStyle("가시오", listOf("시오"))` → true
  - `yes`: "응", "그래 보내", "그리하라" → true; `no`: "아니", "아니 보내", "취소해" → false; `unclear`: "음…" → null
  - AgentTest `promptHasNameAndShortStyle`: `systemPrompt(t, Locale.KOREA, "빌레")` contains "빌레" and "짧게".
- [ ] **Step 2:** `./gradlew :core:test` → FAIL(미정의).
- [ ] **Step 3:** 구현.
- [ ] **Step 4:** → PASS. **Step 5:** 커밋 `feat(core): 빌레 이름, 말투·예아니오 판정`.

### Task 2: 잠금 정책

**Files:** Create `core/src/main/kotlin/eve/core/LockPolicy.kt`; Test `LockPolicyTest.kt`

**Interfaces — Produces:**
- `data class SecurityContext(val locked: Boolean = false, val voiceVerified: Boolean = false, val styleOk: Boolean = false, val rulesEnabled: Boolean = true)`
- `enum class Decision { ALLOW, CONFIRM, REQUIRE_UNLOCK }`
- `fun decide(action: Action, ctx: SecurityContext, isFavorite: Boolean): Decision`
  - 잠금 아님: SendSms/Call → CONFIRM, 나머지 ALLOW (1단계 동작 유지).
  - 잠금 + (rulesEnabled=false 또는 voiceVerified=false): SetAlarm/SetTimer → ALLOW, 나머지 REQUIRE_UNLOCK.
  - 잠금 + 목소리 O + 말투 X: SetAlarm/SetTimer/FindContact → ALLOW; SendSms/Call → 즐겨찾기면 CONFIRM 아니면 REQUIRE_UNLOCK; OpenApp/SearchInApp/OpenUrl → REQUIRE_UNLOCK.
  - 잠금 + 목소리 O + 말투 O: SetAlarm/SetTimer/FindContact → ALLOW; SendSms/Call → 즐겨찾기면 ALLOW 아니면 CONFIRM; OpenApp/SearchInApp/OpenUrl → CONFIRM.
- `fun interface Unlocker { suspend fun unlock(): Boolean }`

- [ ] **Step 1: 실패 테스트** — 위 표의 각 칸 1개씩 + `unverifiedNeverSendsSms`: locked, voice X, style O, favorite → REQUIRE_UNLOCK; `unlockedSmsStillConfirms`.
- [ ] **Step 2–4:** FAIL → 구현 → PASS. **Step 5:** 커밋 `feat(core): 잠금 상태 실행 정책`.

### Task 3: 대기 조건

**Files:** Create `core/src/main/kotlin/eve/core/ListenCondition.kt`; Test `ListenConditionTest.kt`

**Interfaces — Produces:**
- `fun normalizeSsid(raw: String?): String?` — 앞뒤 따옴표 제거, `<unknown ssid>`·빈 문자열 → null.
- `fun shouldListen(enabled: Boolean, screenOn: Boolean, currentSsid: String?, homeSsid: String?): Boolean` — 내부에서 둘 다 normalize.

- [ ] **Step 1: 실패 테스트:** `normalizeSsid("\"우리집\"")=="우리집"`, `normalizeSsid("<unknown ssid>")==null`; `shouldListen(true,false,"\"카페\"","우리집")==true`; `(true,false,"\"우리집\"","우리집")==false`; `(true,true,null,"우리집")==false`; `(false,false,null,null)==false`; `(true,false,null,null)==true`.
- [ ] **Step 2–4.** **Step 5:** 커밋 `feat(core): 대기 조건`.

### Task 4: 호출어 매칭, fbank, 화자 판정

**Files:** Create `core/src/main/kotlin/eve/core/voice/WakeMatcher.kt`, `voice/Fbank.kt`, `voice/SpeakerVerifier.kt`; Test `core/src/test/kotlin/eve/core/voice/*Test.kt`

**Interfaces — Produces:**
- `fun cosine(a: FloatArray, b: FloatArray): Float`
- `class WakeMatcher(templates: List<FloatArray>, threshold: Float = 0.70f, consecutive: Int = 2, cooldownFrames: Int = 25) { fun feed(embedding: FloatArray): Boolean; fun reset() }`
- `fun pickTemplate(windows: List<FloatArray>, energies: List<Float>): FloatArray` — 에너지 최대 창의 특징.
- `object Fbank { fun compute(samples: FloatArray, sampleRate: Int = 16000, numBins: Int = 80): Array<FloatArray> }` — samples는 -1..1 실수, kaldi 규약(프레임 400/쉬프트 160, snip_edges, preemph 0.97, povey 창, 512 FFT, 멜 20Hz–8000Hz, log(max(e, 1e-10))), 마지막에 열별 평균 빼기.
- `fun meanEmbedding(list: List<FloatArray>): FloatArray` (L2 정규화)
- `class SpeakerVerifier(enrolled: FloatArray, threshold: Float = 0.45f) { fun verify(embedding: FloatArray): Boolean }`

- [ ] **Step 1: 실패 테스트:**
  - `triggersAfterConsecutive`: 템플릿 t, `feed(t)`→false, `feed(t)`→true
  - `ignoresDissimilar`: 직교 벡터 10회 → 모두 false
  - `cooldownAfterTrigger`: 트리거 후 25회 `feed(t)` → 모두 false, 그 뒤 2회 → true
  - `pickTemplateMaxEnergy`
  - `fbankShape`: 1초(16000) → 98행 × 80열
  - `fbankMeanNormalized`: 각 열 평균 |x| < 1e-4
  - `fbankToneLandsInRightBin`: 1kHz 사인 → (정규화 전 값으로) 최대 bin이 1kHz 멜 bin ±1 — 정규화 전 결과를 보려고 `compute(..., normalize = false)` 파라미터 추가.
  - `verifierAcceptsSame` / `verifierRejectsOrthogonal`; `meanEmbeddingIsUnitLength`.
- [ ] **Step 2–4.** **Step 5:** 커밋 `feat(core): 호출어 매칭, fbank, 화자 판정`.

### Task 5: 앱 — 이름 변경, 설정, 실행 정책 연결

**Files:** Modify `app/src/main/res/values/strings.xml`(app_name 빌레), `data/SecureSettings.kt`, `exec/AndroidActionExecutor.kt`, `ui/ChatController.kt`, `ui/SettingsScreen.kt`, `assist/EveSession.kt`(제목 이름)

**Interfaces — Produces:**
- SecureSettings 추가: `assistantName`(기본 DEFAULT_NAME), `wakeEnabled`, `homeSsid: String?`, `wakeThreshold`(0.70), `speakerThreshold`(0.45), `styleEndings: List<String>`(쉼표 구분 저장), `lockRulesEnabled`(true).
- ChatController: `var security: SecurityContext`(기본 잠금 아님), `send()`가 사용자 문장으로 `styleOk = matchesStyle(text, settings.styleEndings)` 갱신; `var unlocker: Unlocker?`; Agent에 이름 전달.
- AndroidActionExecutor(context, gate, securityProvider: () -> SecurityContext, unlocker: () -> Unlocker?, onLaunched) — 실행 전 `decide(action, security, isFavorite(to))`: ALLOW → 실행, CONFIRM → `gate.ask` 후 실행, REQUIRE_UNLOCK → `unlocker?.unlock() == true`면 실행 아니면 `"잠금 해제가 필요해요"`. SendSms/Call의 기존 무조건 확인은 정책으로 대체. `isFavorite(number)`: PhoneLookup `STARRED`.
- SettingsScreen에 이름, 감도 2개, 말투 어미, 잠금 규칙 스위치, "지금 와이파이를 집으로 등록"(현재 SSID 저장, 위치 권한 필요 안내) 추가.

- [ ] **Step 1:** 구현. **Step 2:** `./gradlew :core:test` PASS + 푸시 후 CI `assembleDebug` 성공. **Step 3:** 커밋 `feat(app): 빌레 이름, 잠금 정책 연결, 설정 확장`.

### Task 6: 앱 — 모델 실행과 음성 등록

**Files:** Create `app/src/main/assets/melspectrogram.onnx`, `embedding_model.onnx`(위 URL에서 받아 커밋), `voice/WakeEngine.kt`, `voice/SpeakerEngine.kt`, `voice/ModelStore.kt`, `voice/Enrollment.kt`, `ui/EnrollScreen.kt`; Modify `app/build.gradle.kts`(ORT 의존성), `MainActivity.kt`(탭 "목소리 등록")

**Interfaces — Produces:**
- `class WakeEngine(context, matcher: WakeMatcher)` — `fun process(chunk: ShortArray): Boolean`(1280샘플; 이전 480샘플 붙여 melspec → `x/10+2` → 멜 버퍼(최근 76프레임) → embedding(입력 [1,76,32,1]) → matcher), `fun embeddingsOf(audio: ShortArray): Pair<List<FloatArray>, List<Float>>`(등록용: 창별 특징·에너지), `close()`. ORT 입력/출력 이름은 세션에서 첫 번째 것을 사용.
- `class SpeakerEngine(modelFile: File)` — `fun embed(samples: FloatArray): FloatArray`(Fbank → [1,T,80] → 출력 첫 번째, L2 정규화), `close()`.
- `object ModelStore { fun speakerModel(context): File; suspend fun ensureSpeakerModel(context, onProgress: (Int) -> Unit): File }` — filesDir 다운로드(OkHttp), 임시 파일 후 rename.
- `object Enrollment { fun saveWake(context, templates: List<FloatArray>); fun loadWake(context): List<FloatArray>; fun saveSpeaker(context, emb: FloatArray); fun loadSpeaker(context): FloatArray?; fun isComplete(context): Boolean }` — filesDir JSON.
- EnrollScreen: 모델 다운로드 진행 → "빌레"(설정 이름) 5회(각 2초 녹음) → 문장 3개(각 4초: "오늘 날씨 어때", "엄마한테 문자 보내렴", "내일 아침 일곱 시에 알람 맞춰 주거라") → 저장. 녹음은 AudioRecord 16kHz mono PCM16.

- [ ] **Step 1:** 모델 2개 다운로드해 assets에 커밋(크기 확인: 1087958, 1326578 바이트).
- [ ] **Step 2:** 구현. **Step 3:** CI 성공 확인. **Step 4:** 커밋 `feat(app): 호출어·화자 모델 실행, 목소리 등록`.

### Task 7: 앱 — 상시 대기 서비스와 핸즈프리 화면

**Files:** Create `wake/WakeService.kt`, `wake/HandsFreeActivity.kt`; Modify `AndroidManifest.xml`, `voice/Speaker.kt`(발화 완료 콜백), `voice/VoiceHelper.kt`(autoListen, 말로 확인), `ui/OnboardingScreen.kt`, `ui/SettingsScreen.kt`(대기 켜기 → 서비스 시작), `README.md`

**Interfaces — Produces:**
- `WakeService` (foregroundServiceType="microphone", 상시 알림 "빌레 대기 중 / 집이라 쉬는 중"): 화면 on/off 리시버 + NetworkCallback(API31+ `FLAG_INCLUDE_LOCATION_INFO`, 그 외 WifiManager)로 `shouldListen` 재평가 → AudioRecord 루프 시작/중지. 최근 2초 오디오 링버퍼. 트리거 시: 녹음 중지 → 마지막 1.5초로 `SpeakerVerifier.verify` → `controller.security = SecurityContext(locked = keyguard.isKeyguardLocked, voiceVerified = …, rulesEnabled = settings.lockRulesEnabled)` → 전체 화면 알림 PendingIntent로 HandsFreeActivity 실행 + 진동. `companion fun start(context)`, `stop(context)`. 등록 미완료면 시작 거부.
- `HandsFreeActivity`: `setShowWhenLocked(true)`, `setTurnScreenOn(true)`; ChatScreen + ConfirmCard; `gate.setUiVisible` on resume/pause; 시작 시 바로 듣기; 답변 낭독 끝나면 다시 듣기; 8초 무음(인식 결과 없음) 2회면 finish; `controller.unlocker = Unlocker { requestDismissKeyguard 결과 }`; 확인 요청이 오면 질문 낭독 → 듣기 → `parseYesNo` → true/false면 `gate.answer`, null이면 한 번 더 묻고 또 null이면 취소. finish 시 `controller.security = SecurityContext()` 리셋, 서비스에 재평가 요청.
- 매니페스트 권한: FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE, POST_NOTIFICATIONS, USE_FULL_SCREEN_INTENT, ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION, ACCESS_WIFI_STATE, ACCESS_NETWORK_STATE, VIBRATE, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS.
- Onboarding 추가 단계: 알림 권한, 위치 "항상 허용"(앱 설정으로 이동), 전체 화면 알림 설정 열기(`ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`, API34+), 배터리 최적화 제외 요청.

- [ ] **Step 1:** 구현. **Step 2:** CI 성공 확인. **Step 3:** README 체크리스트 추가: 등록 → 대기 켜기 → 집 와이파이에서 알림 "쉬는 중" 확인 → 와이파이 끄고 화면 끔 → "빌레" → 화면 켜지며 듣기 → "시간" / "언제 알람" / "엄마 문자 늦어"(즐겨찾기, 말로 확인) / "엄마한테 늦는다고 보내렴"(바로 전송) / 다른 사람 목소리 → 문자 시 잠금 해제 요청. **Step 4:** 커밋 `feat(app): 상시 대기 서비스, 잠금화면 핸즈프리`.
